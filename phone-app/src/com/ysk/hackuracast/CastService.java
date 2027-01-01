package com.ysk.hackuracast;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.SystemClock;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.util.Log;
import android.view.Surface;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.Enumeration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public final class CastService extends Service {
    public static final String ACTION_START_STANDBY = "com.ysk.hackuracast.START_STANDBY";
    public static final String ACTION_START_BROWSER = "com.ysk.hackuracast.START_BROWSER";
    public static final String ACTION_START_MIRROR = "com.ysk.hackuracast.START_MIRROR";
    public static final String ACTION_SYNC_CONFIG = "com.ysk.hackuracast.SYNC_CONFIG";
    public static final String ACTION_NAVIGATE = "com.ysk.hackuracast.NAVIGATE";
    public static final String ACTION_TYPE_IN_PAGE = "com.ysk.hackuracast.TYPE_IN_PAGE";
    public static final String ACTION_VOICE_START = "com.ysk.hackuracast.VOICE_START";
    public static final String ACTION_SEND_VEHICLE_OTA = "com.ysk.hackuracast.SEND_VEHICLE_OTA";
    public static final String EXTRA_OTA_PATH = "ota_path";
    public static final String ACTION_DIAG_CMD = "com.ysk.hackuracast.DIAG_CMD";
    public static final String EXTRA_DIAG_JSON = "diag_json";
    static final String ACTION_CAR_GONE = "com.ysk.hackuracast.CAR_GONE";
    static final String EXTRA_FROM_CAR = "from_car";
    private static final long CAR_GONE_GRACE_MS = 180000L;
    /** linux/tcp.h; the Android constant is not public. */
    private static final int TCP_USER_TIMEOUT = 18;
    public static final String ACTION_STOP = "com.ysk.hackuracast.STOP";

    public static final String EXTRA_RESULT_CODE = "result_code";
    public static final String EXTRA_RESULT_DATA = "result_data";
    public static final String EXTRA_HOST = "host";
    public static final String EXTRA_PORT = "port";
    public static final String EXTRA_WIDTH = "width";
    public static final String EXTRA_HEIGHT = "height";
    public static final String EXTRA_AUDIO = "audio";
    public static final String EXTRA_FILL = "fill";
    public static final String EXTRA_URL = "url";

    public static final String ACTION_STATE = "com.ysk.hackuracast.STATE";
    public static final String EXTRA_RUNNING = "running";
    public static final String EXTRA_MODE = "mode";
    public static final String EXTRA_MESSAGE = "message";

    public static final int MODE_NONE = 0;
    public static final int MODE_BROWSER = 1;
    public static final int MODE_MIRROR = 2;
    public static final int MODE_STANDBY = 3;

    public static final int CTRL_STOP_FROM_CAR = 0x10;
    public static final int CTRL_TAP = 0x11;
    public static final int CTRL_SCROLL = 0x12;
    public static final int CTRL_BACK = 0x13;
    public static final int CTRL_TOUCH_DOWN = 0x14;
    public static final int CTRL_TOUCH_MOVE = 0x15;
    public static final int CTRL_TOUCH_UP = 0x16;
    public static final int CTRL_OPEN_APP = 0x17;
    public static final int CTRL_RETURN_STANDBY = 0x18;
    // 0x19-0x1b belong to the wallpaper transfer
    public static final int CTRL_MEDIA_KEY = 0x1c; // + 1 byte: Android key code
    public static final int CTRL_VOICE = 0x1d;
    public static final int CTRL_ASK_WELCOME = 0x1e; // + 1 byte: style the vehicle is missing
    public static final int CTRL_CAR_VERSION = 0x1f; // + 1 byte: 0x80 | mirror version
    private static final int TYPE_WELCOME = 10;
    private static final int TYPE_SPLIT = 11;
    private static final int TYPE_MEDIA_META = 12;
    private static final int TYPE_OTA_START = 13;
    private static final int TYPE_OTA_CHUNK = 14;
    private static final int TYPE_OTA_FINISH = 15;
    private static final int TYPE_DIAG_CMD = 16;
    public static final int CTRL_SPLIT = 0x20; // + 1 byte: bit 0 on, the rest the width / 16 on a 720 row screen (0x81: 1280, vehicle mirror24)
    public static final int CTRL_COVER = 0x21; // legacy (+ 1 byte), ignored so video always stays visible
    public static final int CTRL_OTA_STATUS = 0x22; // + 1B code + 2B utf8_len + utf8_msg
    public static final int CTRL_DIAG_META = 0x23;  // + 4B big-endian len + utf8_json
    public static final int CTRL_DIAG_CHUNK = 0x24; // + 4B big-endian len + raw zip bytes
    static volatile String otaStatus = "";
    static volatile boolean otaBusy = false;
    /** The vehicle shows its map beside the video. */
    private volatile int split; // columns the vehicle shows, 0 = all

    private static final String TAG = "HackuraCast";
    private static final String CHANNEL_ID = "hackura_cast_channel";
    private static final int NOTIF_ID = 1001;

    private static final int MAGIC = 0x484B4D52; // "HKMR"
    private static final int VERSION = 1;
    private static final int FLAG_AUDIO = 1;
    private static final int FLAG_FILL = 2;
    private static final int FLAG_STANDBY = 4;

    private static final int TYPE_CONFIG = 1;
    private static final int TYPE_VIDEO = 2;
    private static final int TYPE_AUDIO = 3;
    private static final int TYPE_PING = 4;
    private static final int TYPE_STOP = 5;
    private static final int TYPE_LAUNCHER_SYNC = 6;
    private static final int TYPE_STREAM_START = 7;
    private static final int TYPE_STREAM_STOP = 8;

    public static volatile boolean isRunning = false;
    public static volatile int activeMode = MODE_NONE;
    public static volatile String lastStatus = "Idle";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final java.util.concurrent.ExecutorService mediaTxExecutor =
        java.util.concurrent.Executors.newSingleThreadExecutor();
    /** Milliseconds the picture waits for the car's sound while a video plays. Set from the phone app, live. */
    static volatile int videoDelayMs = 0;

    private volatile boolean stopping = false;
    private volatile boolean browserStreamActive = false;

    private String cfgHost = "192.168.49.1";
    private int cfgPort = 5299;
    private int cfgWidth = 1600;
    private int cfgHeight = 720;
    private boolean cfgFill = true;

    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private CarBrowserPresentation browserPresentation;
    private SpeechRecognizer speechRecognizer;
    private MediaCodec encoder;
    private AudioRecord audioRecord;
    private PowerManager.WakeLock wakeLock;
    private volatile Socket socket;
    private final Object writeLock = new Object();
    private volatile DataOutputStream outStream;
    /** Current connection to the car, only to tell which kind of network it uses. */
    private static volatile Socket carLink;
    static volatile PhotoLink photoLink;
    static volatile String photoStatus="Choose a photo and adjust its crop for the launcher.";
    private void photoMessage(String text) {
        photoStatus=text;
        broadcastState(isRunning,activeMode,lastStatus);
    }
    final class PhotoLink {
        private final Socket peer;
        private final DataOutputStream output;
        private final long expires=android.os.SystemClock.elapsedRealtime()+115000L;
        private volatile boolean pending;
        PhotoLink(Socket peer) { this.peer=peer; output=outStream; }
        boolean ready() {
            return !pending && photoLink==this && activeMode==MODE_STANDBY && !stopping
                && socket==peer && !peer.isClosed() && output!=null && output==outStream
                && android.os.SystemClock.elapsedRealtime()<expires;
        }
        void send(byte[] jpeg) throws IOException {
            synchronized(writeLock) {
                if (!ready() || jpeg.length==0 || jpeg.length>1572864) throw new IOException("Wallpaper unavailable");
                pending=true;
                output.writeByte(9);
                output.writeInt(jpeg.length);
                output.write(jpeg);
                output.flush();
            }
            mainHandler.postDelayed(()->{
                if(photoLink==this && pending) {
                    photoLink=null;
                    photoMessage("No confirmation. Check the launcher before retrying.");
                }
            },15000);
        }
    }
    private volatile Thread sessionThread;
    /** When to stop looking for the car after its Bluetooth left; 0 while it is present. */
    private volatile long giveUpAt;
    private Thread encoderPumpThread;
    private Thread audioThread;
    private Thread controlThread;
    private Thread pingThread;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        videoDelayMs = getSharedPreferences("hackura_cast_prefs", MODE_PRIVATE).getInt("av_delay", FrameDelay.DEFAULT_MS);
        if (intent != null && ACTION_CAR_GONE.equals(intent.getAction())) {
            if (!isRunning) stopSelf();
            else if (giveUpAt == 0L) giveUpAt = SystemClock.elapsedRealtime() + CAR_GONE_GRACE_MS;
            return START_NOT_STICKY;
        }
        if (intent == null || ACTION_STOP.equals(intent.getAction())) {
            stopCast("Stopped");
            stopSelf();
            return START_NOT_STICKY;
        }
        String action = intent.getAction();
        if (ACTION_SYNC_CONFIG.equals(action)) {
            if (isRunning && outStream != null) {
                new Thread(new Runnable() {
                    @Override public void run() { sendLauncherConfig(); }
                }, "HackuraCast-Sync").start();
            }
            return START_NOT_STICKY;
        }
        if (ACTION_NAVIGATE.equals(action)) {
            final String url = intent.getStringExtra(EXTRA_URL);
            if (url != null && !url.trim().isEmpty()) {
                if (activeMode == MODE_STANDBY && outStream != null) {
                    new Thread(new Runnable() {
                        @Override public void run() { startOnDemandBrowserStream(url.trim()); }
                    }, "HackuraCast-WakeApp").start();
                } else {
                    final CarBrowserPresentation p = browserPresentation;
                    if (p != null) {
                        mainHandler.post(new Runnable() { @Override public void run() { p.loadUrlOrSearch(url.trim()); } });
                    }
                }
            }
            return START_NOT_STICKY;
        }
        if (ACTION_TYPE_IN_PAGE.equals(action)) {
            final String txt = intent.getStringExtra(EXTRA_URL);
            final CarBrowserPresentation p = browserPresentation;
            if (p != null && txt != null) {
                mainHandler.post(new Runnable() { @Override public void run() { p.typeInPageFromRemote(txt); } });
            }
            return START_NOT_STICKY;
        }
        if (ACTION_VOICE_START.equals(action)) {
            mainHandler.post(new Runnable() { @Override public void run() { startVoiceOnMainThread(); } });
            return START_NOT_STICKY;
        }
        if (ACTION_SEND_VEHICLE_OTA.equals(action)) {
            final String path = intent.getStringExtra(EXTRA_OTA_PATH);
            if (path != null && !path.isEmpty()) {
                new Thread(new Runnable() {
                    @Override public void run() { sendVehicleOta(new java.io.File(path)); }
                }, "HackuraCast-OtaTx").start();
            }
            return START_NOT_STICKY;
        }
        if (ACTION_DIAG_CMD.equals(action)) {
            final String diagJson = intent.getStringExtra(EXTRA_DIAG_JSON);
            if (diagJson != null && !diagJson.isEmpty()) {
                mediaTxExecutor.execute(new Runnable() {
                    @Override public void run() {
                        if (!isRunning || outStream == null) {
                            VehicleDiagClient.busy = false;
                            VehicleDiagClient.statusMessage = "Connect Hands-Free Standby to access vehicle diagnostics.";
                            broadcastState(isRunning, activeMode, lastStatus);
                            return;
                        }
                        try {
                            sendPacket(TYPE_DIAG_CMD, diagJson.getBytes("UTF-8"));
                        } catch (Exception e) {
                            VehicleDiagClient.busy = false;
                            VehicleDiagClient.statusMessage = "Failed sending diagnostic request: " + e.getMessage();
                            broadcastState(isRunning, activeMode, lastStatus);
                        }
                    }
                });
            }
            return START_NOT_STICKY;
        }

        final boolean standbyMode = ACTION_START_STANDBY.equals(action);
        final boolean browserMode = ACTION_START_BROWSER.equals(action);
        final boolean mirrorMode = ACTION_START_MIRROR.equals(action);
        if (!standbyMode && !browserMode && !mirrorMode) return START_NOT_STICKY;
        giveUpAt = 0L;
        // Bluetooth came back while a session is already running or retrying: leave it alone.
        if (standbyMode && intent.getBooleanExtra(EXTRA_FROM_CAR, false) && isRunning && !stopping) return START_NOT_STICKY;

        final int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0);
        final Intent resultData = intent.getParcelableExtra(EXTRA_RESULT_DATA);
        final String host = intent.getStringExtra(EXTRA_HOST);
        final int port = intent.getIntExtra(EXTRA_PORT, 5299);
        final int width = intent.getIntExtra(EXTRA_WIDTH, mirrorMode ? 1280 : 1600);
        final int height = intent.getIntExtra(EXTRA_HEIGHT, 720);
        final boolean directAudio = intent.getBooleanExtra(EXTRA_AUDIO, false);
        final boolean fill = intent.getBooleanExtra(EXTRA_FILL, !mirrorMode);
        final String initialUrl = intent.getStringExtra(EXTRA_URL);

        if (host == null || host.trim().isEmpty()) {
            broadcastState(false, MODE_NONE, "Missing vehicle host IP");
            stopSelf();
            return START_NOT_STICKY;
        }
        if (mirrorMode && resultData == null) {
            broadcastState(false, MODE_NONE, "Missing screen capture permission");
            stopSelf();
            return START_NOT_STICKY;
        }

        boolean sameReceiver = cfgHost.equals(host.trim()) && cfgPort == port;
        cfgHost = host.trim();
        cfgPort = port;
        cfgWidth = width;
        cfgHeight = height;
        cfgFill = fill;

        // If already connected to the same vehicle (Standby or Browser), preserve warm apps!
        if (standbyMode && sameReceiver && isRunning
                && (activeMode == MODE_STANDBY || activeMode == MODE_BROWSER) && outStream != null) {
            final boolean wasBrowser = (activeMode == MODE_BROWSER);
            new Thread(new Runnable() {
                @Override public void run() {
                    if (wasBrowser) pauseBrowserStream(true, true);
                    sendLauncherConfig();
                }
            }, "HackuraCast-SyncWarm").start();
            return START_NOT_STICKY;
        }

        // If already connected (Standby or Browser) to the same vehicle and user tapped Open Browser, wake/switch directly!
        if (browserMode && sameReceiver && isRunning
                && (activeMode == MODE_STANDBY || activeMode == MODE_BROWSER) && outStream != null) {
            final String target = (initialUrl != null && !initialUrl.trim().isEmpty()) ? initialUrl.trim() : "";
            new Thread(new Runnable() {
                @Override public void run() { startOnDemandBrowserStream(target); }
            }, "HackuraCast-WakeDirect").start();
            return START_NOT_STICKY;
        }

        ensureNotificationChannel();
        Notification notif = buildNotification(standbyMode
            ? "Hands-free Standby — waiting for vehicle"
            : ((browserMode ? "Car Browser: " : "Mirror: ") + "connecting to vehicle…"));
        if (Build.VERSION.SDK_INT >= 29) {
            int fgType = mirrorMode
                ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                : ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK;
            if (mirrorMode || !startForegroundWithMic(notif)) startForeground(NOTIF_ID, notif, fgType);
        } else {
            startForeground(NOTIF_ID, notif);
        }

        Thread prevSession = sessionThread;
        sessionThread = null; // a session still waiting on the network must not touch the new one
        stopCastInternal();
        if (prevSession != null && prevSession != Thread.currentThread() && prevSession.isAlive()) {
            prevSession.interrupt();
            try { prevSession.join(1200); } catch (InterruptedException ignored) { }
        }
        stopping = false;
        isRunning = true;
        activeMode = standbyMode ? MODE_STANDBY : (browserMode ? MODE_BROWSER : MODE_MIRROR);
        broadcastState(true, activeMode, standbyMode
            ? "Standby: connecting to vehicle…"
            : "Connecting to vehicle…");

        sessionThread = new Thread(new Runnable() {
            @Override public void run() {
                if (standbyMode) {
                    runStandbyLoop();
                } else if (browserMode) {
                    runStandbyThenBrowser(initialUrl);
                } else {
                    runMirrorSession(resultCode, resultData, directAudio);
                }
            }
        }, "HackuraCast-Session");
        sessionThread.start();

        return START_NOT_STICKY;
    }

    /**
     * Phase 2 Hands-Free Standby Loop:
     * Keeps a zero-CPU TCP connection to vehicle port 5299, syncs Launcher theme & ordered apps,
     * and wakes VirtualDisplay + H.264 encoder ONLY when the user taps an app on the vehicle launcher.
     */
    private void runStandbyLoop() {
        int consecutiveFailures = 0;
        while (!stopping && isCurrentSession()) {
            boolean connected = false;
            try {
                android.content.SharedPreferences saved = getSharedPreferences("hackura_cast_prefs", MODE_PRIVATE);
                cfgHost = saved.getString("host", cfgHost);
                cfgPort = saved.getInt("port", cfgPort);
                Socket s = connectOverLocalWifi(cfgHost, cfgPort);
                if (stopping || !isCurrentSession()) { closeQuietly(s); break; }
                connected = true;
                consecutiveFailures = 0;
                detectDeadLink(s);
                acquireWakeLock();
                socket = s;
                outStream = new DataOutputStream(new BufferedOutputStream(s.getOutputStream(), 65536));

                // Handshake with FLAG_STANDBY so vehicle marks Phone Ready and stays on Launcher
                int flags = FLAG_STANDBY | (cfgFill ? FLAG_FILL : 0);
                synchronized (writeLock) {
                    outStream.writeInt(MAGIC);
                    outStream.writeShort(VERSION);
                    outStream.writeShort(cfgWidth);
                    outStream.writeShort(cfgHeight);
                    outStream.writeShort(flags);
                    outStream.flush();
                }

                sendLauncherConfig();
                AppUpdater.checkOncePerDay(this);
                activeMode = MODE_STANDBY;
                updateNotification("Vehicle connected (Hands-Free Standby — tap any app in car)");
                broadcastState(true, MODE_STANDBY, "Vehicle connected — Hands-Free Ready! Tap any app on car Launcher.");

                startPingThread();
                runControlLoopBlocking(s, true);
                if (!stopping && isCurrentSession())
                    broadcastState(true, MODE_STANDBY, "Vehicle link closed — reconnecting…");
            } catch (Exception e) {
                if (stopping || !isCurrentSession()) break;
                consecutiveFailures++;
                Log.w(TAG, "Standby connect/loop retry #" + consecutiveFailures + ": " + e.getMessage());
                if (consecutiveFailures >= 2 && (consecutiveFailures % 2 == 0)) {
                    broadcastState(true, MODE_STANDBY, "Searching Wi-Fi / Hotspot for vehicle IP\u2026");
                    String discovered = discoverVehicleIp(this);
                    if (discovered != null && !discovered.isEmpty()) {
                        if (!discovered.equals(cfgHost)) {
                            Log.i(TAG, "AUTO_DISCOVERY_RECOVERED old=" + cfgHost + " new=" + discovered);
                            cfgHost = discovered;
                            getSharedPreferences("hackura_cast_prefs", MODE_PRIVATE).edit()
                                .putString("host", discovered).putInt("port", 5299).apply();
                        }
                        consecutiveFailures = 0;
                        broadcastState(true, MODE_STANDBY, "Found vehicle at " + discovered + " — connecting\u2026");
                        continue;
                    }
                }
                broadcastState(true, MODE_STANDBY, "Standby: vehicle unreachable at " + cfgHost + ". Open Connection Doctor.");
            } finally {
                if (isCurrentSession()) {
                    pauseBrowserStream(false, false);
                    stopPingThread();
                    outStream = null;
                    closeQuietly(socket);
                    socket = null;
                    releaseWakeLock();
                }
            }
            if (giveUpAt != 0L) {
                long now = SystemClock.elapsedRealtime();
                if (connected) giveUpAt = now + CAR_GONE_GRACE_MS;
                else if (now >= giveUpAt) { lastStatus = "Car is off"; break; }
            }
            if (!stopping) {
                try { Thread.sleep(1500); } catch (InterruptedException ie) { break; }
            }
        }
        if (!isCurrentSession()) return;
        destroyBrowserSession();
        isRunning = false;
        activeMode = MODE_NONE;
        broadcastState(false, MODE_NONE, lastStatus);
        stopSelf();
    }

    private boolean isCurrentSession() { return Thread.currentThread() == sessionThread; }

    /**
     * The car can lose power without closing the connection. With the ping every 4 s, Android then closes it after
     * 15 s without an answer instead of several minutes, and Standby connects again when the car comes back.
     */
    private static void detectDeadLink(Socket s) {
        carLink = s;
        try { s.setKeepAlive(true); } catch (IOException ignored) { }
        // A deep queue plays seconds of old picture after a network pause, with the sound already ahead.
        try { s.setSendBufferSize(128 << 10); } catch (IOException ignored) { }
        try (android.os.ParcelFileDescriptor fd = android.os.ParcelFileDescriptor.fromSocket(s)) {
            android.system.Os.setsockoptInt(fd.getFileDescriptor(), android.system.OsConstants.IPPROTO_TCP, TCP_USER_TIMEOUT, 15000);
        } catch (Exception e) {
            Log.w(TAG, "No dead link timeout: " + e.getMessage());
        }
    }

    /** The linked Bluetooth device connected: look for the car in Standby, unless a session already runs. */
    static void startFromCar(Context c) {
        android.content.SharedPreferences p = c.getSharedPreferences("hackura_cast_prefs", MODE_PRIVATE);
        int res = p.getInt("res_idx", 0);
        c.startForegroundService(new Intent(c, CastService.class).setAction(ACTION_START_STANDBY)
            .putExtra(EXTRA_FROM_CAR, true)
            .putExtra(EXTRA_HOST, p.getString("host", "192.168.49.1"))
            .putExtra(EXTRA_PORT, p.getInt("port", 5299))
            .putExtra(EXTRA_WIDTH, res == 1 ? 1920 : (res == 2 ? 1280 : 1600))
            .putExtra(EXTRA_HEIGHT, 720)
            .putExtra(EXTRA_FILL, p.getBoolean("fill", true)));
    }

    /**
     * The linked Bluetooth device left. Wireless Android Auto adapters do this seconds after handing the phone over
     * to Wi-Fi, with the car still on, so the session goes on and only the search for the car gets a time limit.
     */
    static void carGone(Context c) {
        if (isRunning) c.startService(new Intent(c, CastService.class).setAction(ACTION_CAR_GONE));
    }

    /** Connects in Standby + syncs Launcher + immediately opens Car Browser stream, staying in Standby after Exit. */
    private void runStandbyThenBrowser(final String initialUrl) {
        String endMsg = "Disconnected";
        boolean connected = false;
        try {
            Socket s = connectOverLocalWifi(cfgHost, cfgPort);
            if (stopping || !isCurrentSession()) { closeQuietly(s); return; }
            connected = true;
            detectDeadLink(s);
            acquireWakeLock();
            socket = s;
            outStream = new DataOutputStream(new BufferedOutputStream(s.getOutputStream(), 65536));

            int flags = FLAG_STANDBY | (cfgFill ? FLAG_FILL : 0);
            synchronized (writeLock) {
                outStream.writeInt(MAGIC);
                outStream.writeShort(VERSION);
                outStream.writeShort(cfgWidth);
                outStream.writeShort(cfgHeight);
                outStream.writeShort(flags);
                outStream.flush();
            }

            sendLauncherConfig();
            startPingThread();
            startOnDemandBrowserStream(initialUrl == null ? "" : initialUrl);
            runControlLoopBlocking(s, true);
            endMsg = lastStatus;
        } catch (Exception e) {
            if (!stopping) {
                Log.e(TAG, "Browser session error: " + e);
                endMsg = "Error: " + e.getMessage();
            } else {
                endMsg = lastStatus;
            }
        } finally {
            if (isCurrentSession()) {
                if (connected && !stopping && !"Stopped from car".equals(lastStatus)) {
                    // The link was lost, not closed: keep looking for the car, as Standby does.
                    if (giveUpAt == 0L) giveUpAt = SystemClock.elapsedRealtime() + CAR_GONE_GRACE_MS;
                    pauseBrowserStream(false, false);
                    stopPingThread();
                    outStream = null;
                    closeQuietly(socket);
                    socket = null;
                    runStandbyLoop();
                } else {
                    try { sendPacket(TYPE_STOP, null); } catch (Exception ignored) { }
                    stopCastInternal();
                    isRunning = false;
                    activeMode = MODE_NONE;
                    broadcastState(false, MODE_NONE, endMsg);
                    stopSelf();
                }
            }
        }
    }

    private synchronized void startOnDemandBrowserStream(final String url) {
        if (stopping || outStream == null) return;
        final String reqUrl = url == null ? "" : url.trim();
        if (browserStreamActive && browserPresentation != null) {
            if (!reqUrl.isEmpty()) {
                final CarBrowserPresentation p = browserPresentation;
                mainHandler.post(new Runnable() {
                    @Override public void run() { p.resumeFromStandby(reqUrl); }
                });
            }
            return;
        }
        try {
            acquireWakeLock();

            // Notify vehicle to open its video surface & decoder for (cfgWidth x cfgHeight).
            // Mode 1 Car Browser renders natively at widescreen car resolution, so always fill 1920x720.
            int sFlags = FLAG_FILL;
            byte[] startPayload = new byte[] {
                (byte) ((cfgWidth >> 8) & 0xFF), (byte) (cfgWidth & 0xFF),
                (byte) ((cfgHeight >> 8) & 0xFF), (byte) (cfgHeight & 0xFF),
                (byte) ((sFlags >> 8) & 0xFF), (byte) (sFlags & 0xFF)
            };
            sendPacket(TYPE_STREAM_START, startPayload);

            MediaFormat fmt = MediaFormat.createVideoFormat("video/avc", cfgWidth, cfgHeight);
            fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, 5000000);
            fmt.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
            fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            fmt.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 60000L);

            final MediaCodec enc = MediaCodec.createEncoderByType("video/avc");
            enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            Surface inputSurface = enc.createInputSurface();
            enc.start();
            encoder = enc;

            // FAST PATH: Reuse warm VirtualDisplay + Multi-App LRU WebView pool in memory (~20ms instant resume!)
            if (virtualDisplay != null && browserPresentation != null) {
                virtualDisplay.setSurface(inputSurface);
                final CarBrowserPresentation warm = browserPresentation;
                final CountDownLatch resumeLatch = new CountDownLatch(1);
                mainHandler.post(new Runnable() {
                    @Override public void run() {
                        try {
                            warm.resumeFromStandby(reqUrl.isEmpty() ? null : reqUrl);
                        } catch (Throwable ignored) { }
                        resumeLatch.countDown();
                    }
                });
                resumeLatch.await(2, TimeUnit.SECONDS);
            } else {
                // COLD PATH: First launch — create VirtualDisplay + CarBrowserPresentation once and keep warm!
                DisplayManager dm = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
                final VirtualDisplay vd = dm.createVirtualDisplay("HackuraCarDisplay", cfgWidth, cfgHeight, 213, inputSurface, 0);
                virtualDisplay = vd;

                final Exception[] presErr = new Exception[1];
                final CountDownLatch latch = new CountDownLatch(1);
                mainHandler.post(new Runnable() {
                    @Override public void run() {
                        try {
                            CarBrowserPresentation p = new CarBrowserPresentation(
                                CastService.this, vd.getDisplay(), cfgWidth, cfgHeight, reqUrl,
                                new CarBrowserPresentation.Callbacks() {
                                    @Override public void onExitToAa() {
                                        new Thread(new Runnable() {
                                            @Override public void run() { pauseBrowserStream(true, true); }
                                        }, "HackuraCast-StandbyBack").start();
                                    }
                                    @Override public void onUrlChanged(String newUrl) {
                                        if (isRunning && browserStreamActive) {
                                            broadcastState(true, MODE_BROWSER, "Car Browser: " + newUrl);
                                        }
                                    }
                                    @Override public void onSplitRequest() {
                                        new Thread(new Runnable() { @Override public void run() {
                                            try { sendPacket(TYPE_SPLIT, null); } catch (IOException ignored) { }
                                        } }, "HackuraCast-Split").start();
                                    }
                                    @Override public void onMediaMeta(final String json) {
                                        if (json == null || json.isEmpty()) return;
                                        try {
                                            mediaTxExecutor.execute(new Runnable() { @Override public void run() {
                                                try { sendPacket(TYPE_MEDIA_META, json.getBytes("UTF-8")); } catch (IOException ignored) { }
                                            } });
                                        } catch (Exception ignored) { }
                                    }
                                    @Override public void onVoiceRequest() {
                                        startVoiceOnMainThread();
                                    }
                                });
                            p.show();
                            browserPresentation = p;
                            p.setSplit(split);
                        } catch (Exception e) {
                            presErr[0] = e;
                        } finally {
                            latch.countDown();
                        }
                    }
                });
                if (!latch.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Car Browser display timed out");
                if (presErr[0] != null) throw presErr[0];
            }

            browserStreamActive = true;
            activeMode = MODE_BROWSER;
            updateNotification("Car Browser live (" + cfgWidth + "x" + cfgHeight + ") — phone is free");
            broadcastState(true, MODE_BROWSER, "Car Browser live (" + cfgWidth + "x" + cfgHeight + ") — phone free!");

            encoderPumpThread = new Thread(new Runnable() {
                @Override public void run() {
                    MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                    FrameDelay held = new FrameDelay();
                    while (!stopping && browserStreamActive && encoder == enc) {
                        try {
                            sendDue(held, enc);
                            int idx = enc.dequeueOutputBuffer(info, held.waitUs(SystemClock.elapsedRealtime()));
                            if (idx >= 0) {
                                ByteBuffer outBuf = enc.getOutputBuffer(idx);
                                if (outBuf != null && info.size > 0) {
                                    outBuf.position(info.offset);
                                    outBuf.limit(info.offset + info.size);
                                    byte[] bytes = new byte[info.size];
                                    outBuf.get(bytes);
                                    int pktType = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                                        ? TYPE_CONFIG : TYPE_VIDEO;
                                    CarBrowserPresentation bp = browserPresentation;
                                    held.add(SystemClock.elapsedRealtime(), bp != null && bp.videoPlaying ? videoDelayMs : 0, pktType, pktType == TYPE_VIDEO, (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0, bytes);
                                    sendDue(held, enc);
                                }
                                enc.releaseOutputBuffer(idx, false);
                            }
                        } catch (Exception e) {
                            break;
                        }
                    }
                }
            }, "HackuraCast-EncPump");
            encoderPumpThread.setDaemon(true);
            encoderPumpThread.start();
        } catch (Exception e) {
            Log.e(TAG, "Failed to start on-demand browser stream: " + e);
            destroyBrowserSession();
            if (outStream != null) {
                try { sendPacket(TYPE_STREAM_STOP, null); } catch (IOException ignored) { }
            }
            broadcastState(true, MODE_STANDBY, "Stream error: " + e.getMessage());
        }
    }

    /**
     * Pauses ONLY H.264 encoding & network video while keeping VirtualDisplay + WebView warm in RAM
     * so returning from Android Auto resumes the exact video & millisecond instantly (~0.2s, zero reload!).
     */
    private synchronized void pauseBrowserStream(boolean notifyRdx, boolean stillConnected) {
        final boolean keepAudio = stillConnected
            && getSharedPreferences("hackura_cast_prefs", MODE_PRIVATE).getBoolean("bg_audio", true);
        boolean wasActive = browserStreamActive;
        browserStreamActive = false;

        final CarBrowserPresentation p = browserPresentation;
        if (p != null) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                try { stopVoiceOnMainThread(); } catch (Throwable ignored) { }
                try { p.suspendForStandby(keepAudio); } catch (Throwable ignored) { }
            } else {
                final CountDownLatch sLatch = new CountDownLatch(1);
                mainHandler.post(new Runnable() {
                    @Override public void run() {
                        try { stopVoiceOnMainThread(); } catch (Throwable ignored) { }
                        try { p.suspendForStandby(keepAudio); } catch (Throwable ignored) { }
                        sLatch.countDown();
                    }
                });
                try { sLatch.await(800, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) { }
            }
        }

        VirtualDisplay vd = virtualDisplay;
        if (vd != null) {
            try { vd.setSurface(null); } catch (Throwable ignored) { }
        }

        Thread pump = encoderPumpThread;
        encoderPumpThread = null;
        if (pump != null && pump != Thread.currentThread() && pump.isAlive()) {
            try { pump.join(500); } catch (InterruptedException ignored) { }
        }

        MediaCodec enc = encoder;
        encoder = null;
        if (enc != null) {
            try { enc.stop(); } catch (Throwable ignored) { }
            try { enc.release(); } catch (Throwable ignored) { }
        }

        if (notifyRdx && wasActive && outStream != null) {
            try { sendPacket(TYPE_STREAM_STOP, null); } catch (IOException ignored) { }
        }
        if (isRunning && !stopping && outStream != null) {
            activeMode = MODE_STANDBY;
            updateNotification("Vehicle connected (App minimized — instant resume ready)");
            broadcastState(true, MODE_STANDBY, "Back on vehicle launcher (App minimized for instant resume)");
        }
    }

    /** Full teardown called ONLY when stopping/disconnecting the service (safe Android 15/16 order). */
    private synchronized void destroyBrowserSession() {
        browserStreamActive = false;
        final CarBrowserPresentation p = browserPresentation;
        browserPresentation = null;

        // MUST tear down Presentation & WebView on the main thread BEFORE releasing VirtualDisplay,
        // otherwise Android 14/15/16 kills the process with InvalidDisplay/GPU surface crash!
        if (Looper.myLooper() == Looper.getMainLooper()) {
            try { stopVoiceOnMainThread(); } catch (Throwable ignored) { }
            if (p != null) { try { p.teardown(); } catch (Throwable ignored) { } }
        } else {
            final CountDownLatch tdLatch = new CountDownLatch(1);
            mainHandler.post(new Runnable() {
                @Override public void run() {
                    try { stopVoiceOnMainThread(); } catch (Throwable ignored) { }
                    if (p != null) { try { p.teardown(); } catch (Throwable ignored) { } }
                    tdLatch.countDown();
                }
            });
            try { tdLatch.await(2000, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) { }
        }

        VirtualDisplay vd = virtualDisplay;
        virtualDisplay = null;
        if (vd != null) { try { vd.release(); } catch (Throwable ignored) { } }

        Thread pump = encoderPumpThread;
        encoderPumpThread = null;
        if (pump != null && pump != Thread.currentThread() && pump.isAlive()) {
            try { pump.join(500); } catch (InterruptedException ignored) { }
        }

        MediaCodec enc = encoder;
        encoder = null;
        if (enc != null) {
            try { enc.stop(); } catch (Throwable ignored) { }
            try { enc.release(); } catch (Throwable ignored) { }
        }
    }

    /** Mode 2 Fallback: Horizontal Screen Mirror via MediaProjection (for native-only phone apps). */
    private void runMirrorSession(int resultCode, Intent resultData, boolean directAudio) {
        String endMsg = "Disconnected";
        try {
            acquireWakeLock();
            Socket s = connectOverLocalWifi(cfgHost, cfgPort);
            detectDeadLink(s);
            socket = s;
            outStream = new DataOutputStream(new BufferedOutputStream(s.getOutputStream(), 65536));

            int flags = (directAudio ? FLAG_AUDIO : 0) | (cfgFill ? FLAG_FILL : 0);
            synchronized (writeLock) {
                outStream.writeInt(MAGIC);
                outStream.writeShort(VERSION);
                outStream.writeShort(cfgWidth);
                outStream.writeShort(cfgHeight);
                outStream.writeShort(flags);
                outStream.flush();
            }

            MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            MediaProjection mp = mpm.getMediaProjection(resultCode, resultData);
            if (mp == null) throw new IllegalStateException("MediaProjection returned null");
            projection = mp;
            mp.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() {
                    stopCast("Screen sharing ended");
                    stopSelf();
                }
            }, mainHandler);

            MediaFormat fmt = MediaFormat.createVideoFormat("video/avc", cfgWidth, cfgHeight);
            fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, 5000000);
            fmt.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
            fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
            fmt.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100000L);

            MediaCodec enc = MediaCodec.createEncoderByType("video/avc");
            enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            Surface inputSurface = enc.createInputSurface();
            enc.start();
            encoder = enc;

            int dpi = getResources().getDisplayMetrics().densityDpi;
            virtualDisplay = mp.createVirtualDisplay("HackuraCast", cfgWidth, cfgHeight, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, inputSurface, null, null);

            updateNotification("Screen Mirror " + cfgWidth + "x" + cfgHeight);
            broadcastState(true, MODE_MIRROR, "Mirroring " + cfgWidth + "x" + cfgHeight + " to vehicle");

            startPingThread();
            controlThread = new Thread(new Runnable() {
                @Override public void run() { runControlLoopBlocking(socket, false); }
            }, "HackuraCast-MirrorCtrl");
            controlThread.setDaemon(true);
            controlThread.start();

            if (directAudio && Build.VERSION.SDK_INT >= 29) startAudioCapture(mp);

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            FrameDelay held = new FrameDelay();
            android.media.AudioManager am = (android.media.AudioManager) getSystemService(Context.AUDIO_SERVICE);
            long nextCheck = 0L;
            boolean sounding = false;
            while (!stopping) {
                sendDue(held, enc);
                long now = SystemClock.elapsedRealtime();
                // Direct audio shares this connection, so it is not late like the car's own sound.
                if (now >= nextCheck) { nextCheck = now + 500L; sounding = !directAudio && am != null && am.isMusicActive(); }
                int idx = enc.dequeueOutputBuffer(info, held.waitUs(now));
                if (idx >= 0) {
                    ByteBuffer outBuf = enc.getOutputBuffer(idx);
                    if (outBuf != null && info.size > 0) {
                        outBuf.position(info.offset);
                        outBuf.limit(info.offset + info.size);
                        byte[] bytes = new byte[info.size];
                        outBuf.get(bytes);
                        int pktType = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                            ? TYPE_CONFIG : TYPE_VIDEO;
                        held.add(SystemClock.elapsedRealtime(), sounding ? videoDelayMs : 0, pktType, pktType == TYPE_VIDEO, (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0, bytes);
                        sendDue(held, enc);
                    }
                    enc.releaseOutputBuffer(idx, false);
                }
            }
            endMsg = lastStatus;
        } catch (Exception e) {
            if (!stopping) {
                Log.e(TAG, "Mirror error: " + e);
                endMsg = "Error: " + e.getMessage();
            } else {
                endMsg = lastStatus;
            }
        } finally {
            if (isCurrentSession()) {
                try { sendPacket(TYPE_STOP, null); } catch (Exception ignored) { }
                stopCastInternal();
                isRunning = false;
                activeMode = MODE_NONE;
                broadcastState(false, MODE_NONE, endMsg);
                stopSelf();
            }
        }
    }

    private void runControlLoopBlocking(Socket s, boolean browserCapable) {
        if (s == null) return;
        try {
            DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
            while (!stopping && !s.isClosed()) {
                final int cmd;
                try { cmd = in.readUnsignedByte(); } catch (EOFException eof) { break; }
                if(cmd==0x19 && browserCapable && socket==s) {
                    photoLink=new PhotoLink(s);
                    photoMessage("Vehicle ready. Send one wallpaper within two minutes.");
                } else if(cmd==0x1a || cmd==0x1b) {
                    PhotoLink current=photoLink;
                    if(current!=null && current.peer==s) {
                        photoLink=null;
                        photoMessage(cmd==0x1a ? "Wallpaper saved on the vehicle." : "Wallpaper declined. Enable Receive photo again.");
                    }
                } else if (cmd == CTRL_STOP_FROM_CAR) {
                    lastStatus = "Stopped from car";
                    if (!browserCapable) stopping = true;
                    closeQuietly(s);
                    break;
                } else if (cmd == CTRL_RETURN_STANDBY) {
                    if (browserCapable) {
                        pauseBrowserStream(false, true);
                    } else {
                        lastStatus = "Returned to car Launcher";
                        stopping = true;
                        closeQuietly(s);
                        break;
                    }
                } else if (cmd == CTRL_OPEN_APP) {
                    int len = in.readUnsignedShort();
                    if (len == 0) {
                        if (browserCapable && browserPresentation != null) new Thread(new Runnable() {
                            @Override public void run() { startOnDemandBrowserStream(""); }
                        }, "HackuraCast-ResumeApp").start();
                    } else if (len <= 4096) {
                        byte[] buf = new byte[len];
                        in.readFully(buf);
                        final String url = new String(buf, "UTF-8");
                        Log.i(TAG, "CTRL_OPEN_APP url=" + url);
                        if (browserCapable) {
                            new Thread(new Runnable() {
                                @Override public void run() { startOnDemandBrowserStream(url); }
                            }, "HackuraCast-OpenApp").start();
                        }
                    }
                } else if (cmd == CTRL_MEDIA_KEY) {
                    final int key = in.readUnsignedByte();
                    mainHandler.post(new Runnable() { @Override public void run() {
                        CarBrowserPresentation p = browserCapable ? browserPresentation : null;
                        if (p != null) p.handleMediaKey(key); else sendPhoneMediaKey(CastService.this, key);
                    } });
                } else if (cmd == CTRL_CAR_VERSION) {
                    getSharedPreferences("hackura_cast_prefs", MODE_PRIVATE).edit().putInt("car_version", in.readUnsignedByte() & 0x7f).apply();
                    broadcastState(isRunning, activeMode, lastStatus); // repaints the Updates card
                } else if (cmd == CTRL_ASK_WELCOME) {
                    final int style = in.readUnsignedByte();
                    if (browserCapable && activeMode == MODE_STANDBY) new Thread(new Runnable() { @Override public void run() { sendWelcome(style); } }, "HackuraCast-Welcome").start();
                } else if (cmd == CTRL_SPLIT) {
                    int b = in.readUnsignedByte();
                    split = (b & 1) == 0 ? 0 : b == 0x81 ? 1280 : (b >> 1) * 16;
                    mainHandler.post(new Runnable() { @Override public void run() {
                        CarBrowserPresentation p = browserCapable ? browserPresentation : null;
                        if (p != null) p.setSplit(split);
                    } });
                } else if (cmd == CTRL_COVER) {
                    in.readUnsignedByte(); // ignored: keep video visible in split screen at all times
                } else if (cmd == CTRL_OTA_STATUS) {
                    int code = in.readUnsignedByte();
                    int mlen = in.readUnsignedShort();
                    String msg = "";
                    if (mlen > 0 && mlen <= 2048) {
                        byte[] mbuf = new byte[mlen];
                        in.readFully(mbuf);
                        msg = new String(mbuf, "UTF-8");
                    }
                    otaStatus = msg;
                    if (code != 0) otaBusy = false;
                    broadcastState(isRunning, activeMode, lastStatus);
                } else if (cmd == CTRL_DIAG_META) {
                    int mlen = in.readInt();
                    if (mlen > 0 && mlen <= 512 * 1024) {
                        byte[] mbuf = new byte[mlen];
                        in.readFully(mbuf);
                        String meta=new String(mbuf,"UTF-8");
                        try {
                            org.json.JSONObject obj=new org.json.JSONObject(meta);
                            if (obj.optString("op").startsWith("community_")) {
                                CommunityClient.receive(this,obj);
                            } else VehicleDiagClient.onMeta(CastService.this,meta);
                        } catch (org.json.JSONException malformed) { /* ignore unrelated invalid metadata */ }
                        broadcastState(isRunning, activeMode, lastStatus);
                    }
                } else if (cmd == CTRL_DIAG_CHUNK) {
                    int clen = in.readInt();
                    if (clen > 0 && clen <= 1024 * 1024) {
                        byte[] cbuf = new byte[clen];
                        in.readFully(cbuf);
                        VehicleDiagClient.onChunk(cbuf);
                        broadcastState(isRunning, activeMode, lastStatus);
                    }
                } else if (cmd == CTRL_VOICE) {
                    if (browserCapable) mainHandler.post(new Runnable() { @Override public void run() { startVoiceOnMainThread(); } });
                } else if (cmd == CTRL_BACK) {
                    if (browserCapable) {
                        final CarBrowserPresentation p = browserPresentation;
                        if (p != null) mainHandler.post(new Runnable() { @Override public void run() { p.handleBack(); } });
                    } else {
                        HackuraTouchService.handleBack();
                    }
                } else if (cmd == CTRL_SCROLL) {
                    final int dy = in.readShort();
                    if (browserCapable) {
                        final CarBrowserPresentation p = browserPresentation;
                        if (p != null) mainHandler.post(new Runnable() { @Override public void run() { p.injectScroll(dy); } });
                    } else {
                        HackuraTouchService.handleScroll(dy);
                    }
                } else if (cmd == CTRL_TOUCH_DOWN || cmd == CTRL_TOUCH_MOVE || cmd == CTRL_TOUCH_UP || cmd == CTRL_TAP) {
                    final int nx = in.readUnsignedShort();
                    final int ny = in.readUnsignedShort();
                    if (browserCapable) {
                        final CarBrowserPresentation p = browserPresentation;
                        if (p != null) mainHandler.post(new Runnable() { @Override public void run() { p.injectTouch(cmd, nx, ny); } });
                    } else {
                        HackuraTouchService.handleTouch(cmd, nx, ny);
                    }
                }
            }
        } catch (IOException ignored) { }
        finally {
            PhotoLink current=photoLink;
            if(current!=null && current.peer==s) {
                photoLink=null;
                photoMessage("Cast disconnected. Enable Receive photo after reconnecting.");
            }
        }
    }

    /** The vehicle asks once for each animation it does not have yet and keeps it. */
    private void sendWelcome(int style) {
        WelcomeCars.Car car = WelcomeCars.find(this, AppCatalog.load(this).welcomeCar);
        if ((style != 1 && style != 2) || car == null) return;
        try {
            byte[] pack = WelcomeCars.pack(this, car.id, style);
            sendPacket(TYPE_WELCOME, pack);
            Log.i(TAG, "WELCOME_SENT " + car.id + " style=" + style + " bytes=" + pack.length);
        } catch (IOException e) { Log.w(TAG, "WELCOME_SEND_ERR " + e); }
    }

    private void sendVehicleOta(java.io.File apkFile) {
        if (otaBusy) return;
        if (!isRunning || activeMode != MODE_STANDBY || outStream == null) {
            otaStatus = "Connect Hands-Free Standby to the vehicle before sending an update.";
            broadcastState(isRunning, activeMode, lastStatus);
            return;
        }
        otaBusy = true;
        otaStatus = "Checking APK integrity and v1 signature...";
        broadcastState(isRunning, activeMode, lastStatus);
        try {
            VehicleOtaSender.PrepResult prep = VehicleOtaSender.validateLocalApk(this, apkFile);
            if (!prep.ok) {
                otaBusy = false;
                otaStatus = prep.error;
                broadcastState(isRunning, activeMode, lastStatus);
                return;
            }
            sendPacket(TYPE_OTA_START, VehicleOtaSender.encodeStartPayload(
                (int) prep.sizeBytes, prep.versionCode, prep.sha256));
            java.io.FileInputStream fis = new java.io.FileInputStream(apkFile);
            try {
                byte[] buf = new byte[VehicleOtaSender.CHUNK_BYTES];
                long sent = 0L;
                int lastPct = -1;
                int n;
                while ((n = fis.read(buf)) > 0) {
                    if (stopping || outStream == null || activeMode != MODE_STANDBY) {
                        throw new IOException("Connection interrupted during transfer");
                    }
                    byte[] chunk = (n == buf.length) ? buf : java.util.Arrays.copyOf(buf, n);
                    sendPacket(TYPE_OTA_CHUNK, chunk);
                    sent += n;
                    int pct = (int) ((sent * 100L) / prep.sizeBytes);
                    if (pct >= lastPct + 10 || pct == 100) {
                        lastPct = pct;
                        otaStatus = "Sending " + prep.versionName + " to vehicle: " + pct + "%";
                        broadcastState(isRunning, activeMode, lastStatus);
                    }
                }
            } finally {
                try { fis.close(); } catch (IOException ignored) { }
            }
            otaStatus = "Verifying signature on vehicle...";
            broadcastState(isRunning, activeMode, lastStatus);
            sendPacket(TYPE_OTA_FINISH, null);
            // Guard against lost TCP reply after TYPE_OTA_FINISH so otaBusy can never get stuck
            mainHandler.postDelayed(new Runnable() {
                @Override public void run() {
                    if (otaBusy && otaStatus.startsWith("Verifying signature")) {
                        otaBusy = false;
                        otaStatus = "No verification reply from vehicle. Check Cockpit Menu \u2192 System \u2192 Updates.";
                        broadcastState(isRunning, activeMode, lastStatus);
                    }
                }
            }, 30000L);
        } catch (Exception e) {
            otaBusy = false;
            otaStatus = "Vehicle transfer failed: " + e.getMessage();
            broadcastState(isRunning, activeMode, lastStatus);
        } finally {
            try {
                if (apkFile != null && "github-vehicle-ota.apk".equals(apkFile.getName())) {
                    apkFile.delete();
                }
            } catch (Throwable ignored) { }
        }
    }

    /** Automatically discovers the Acura Hackura receiver over Wi-Fi, Hotspot (swlan/ap), or Wi-Fi Direct (p2p). */
    static String discoverVehicleIp(Context ctx) {
        if (ctx == null) return null;
        byte[] query;
        try { query = "HKMR_DISCOVER|2".getBytes("UTF-8"); } catch (Exception e) { return null; }
        ConnectivityManager cm = (ConnectivityManager) ctx.getApplicationContext().getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm != null) {
            Network[] nets = cm.getAllNetworks();
            if (nets != null) {
                for (Network network : nets) {
                    NetworkCapabilities caps = cm.getNetworkCapabilities(network);
                    if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                            || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
                    try (java.net.DatagramSocket sock = new java.net.DatagramSocket()) {
                        network.bindSocket(sock);
                        sock.setBroadcast(true);
                        sock.setSoTimeout(900);
                        sock.send(new java.net.DatagramPacket(query, query.length,
                            InetAddress.getByName("255.255.255.255"), 5298));
                        LinkProperties lp = cm.getLinkProperties(network);
                        if (lp != null) {
                            for (LinkAddress la : lp.getLinkAddresses()) {
                                InetAddress bcast = subnetBroadcast(la.getAddress(), la.getPrefixLength());
                                if (bcast != null) {
                                    try { sock.send(new java.net.DatagramPacket(query, query.length, bcast, 5298)); }
                                    catch (Exception ignored) { }
                                }
                            }
                        }
                        java.net.DatagramPacket reply = new java.net.DatagramPacket(new byte[256], 256);
                        sock.receive(reply);
                        String data = new String(reply.getData(), 0, reply.getLength(), "UTF-8");
                        if (validDiscoveryReply(data, reply.getPort()) && reply.getAddress() instanceof Inet4Address) {
                            return reply.getAddress().getHostAddress();
                        }
                    } catch (Exception ignored) { }
                }
            }
        }
        try {
            java.util.Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                String n = ni.getName();
                if (!(n.startsWith("wlan") || n.startsWith("p2p") || n.startsWith("swlan") || n.startsWith("ap"))
                        || !ni.isUp() || ni.isLoopback()) continue;
                for (java.net.InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    if (!(ia.getAddress() instanceof Inet4Address)) continue;
                    try (java.net.DatagramSocket sock = new java.net.DatagramSocket(new InetSocketAddress(ia.getAddress(), 0))) {
                        sock.setBroadcast(true);
                        sock.setSoTimeout(800);
                        InetAddress bcast = ia.getBroadcast();
                        if (bcast != null) {
                            sock.send(new java.net.DatagramPacket(query, query.length, bcast, 5298));
                        }
                        if (ia.getAddress().getHostAddress().startsWith("192.168.49.")) {
                            sock.send(new java.net.DatagramPacket(query, query.length,
                                InetAddress.getByName("192.168.49.1"), 5298));
                        }
                        java.net.DatagramPacket reply = new java.net.DatagramPacket(new byte[256], 256);
                        sock.receive(reply);
                        String data = new String(reply.getData(), 0, reply.getLength(), "UTF-8");
                        if (validDiscoveryReply(data, reply.getPort()) && reply.getAddress() instanceof Inet4Address) {
                            return reply.getAddress().getHostAddress();
                        }
                    } catch (Exception ignored) { }
                }
            }
        } catch (Exception ignored) { }
        return null;
    }

    static boolean validDiscoveryReply(String data, int port) {
        if (data == null || port != 5298) return false;
        String[] parts = data.split("[|]", -1);
        if (parts.length != 4 || !"HKMR_HERE".equals(parts[0]) || !"5299".equals(parts[2])) return false;
        if (!parts[3].matches("[a-zA-Z0-9 _.-]{1,48}")) return false;
        String[] octs = parts[1].split("[.]", -1);
        if (octs.length != 4) return false;
        for (String o : octs) {
            if (!o.matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(o) > 255) return false;
        }
        int first = Integer.parseInt(octs[0]);
        return first > 0 && first != 127 && first < 224;
    }

    private static InetAddress subnetBroadcast(InetAddress addr, int prefix) {
        if (!(addr instanceof Inet4Address) || prefix < 1 || prefix > 30) return null;
        byte[] ip = addr.getAddress();
        int v = ((ip[0] & 0xFF) << 24) | ((ip[1] & 0xFF) << 16) | ((ip[2] & 0xFF) << 8) | (ip[3] & 0xFF);
        int mask = -1 << (32 - prefix);
        int b = v | ~mask;
        try {
            return InetAddress.getByAddress(new byte[] {
                (byte) (b >>> 24), (byte) (b >>> 16), (byte) (b >>> 8), (byte) b
            });
        } catch (Exception e) { return null; }
    }

    private void sendLauncherConfig() {
        try {
            String json = AppCatalog.toRdxSyncJson(this);
            sendPacket(TYPE_LAUNCHER_SYNC, json.getBytes("UTF-8"));
            Log.i(TAG, "LAUNCHER_SYNC sent bytes=" + json.length());
        } catch (Exception e) {
            Log.w(TAG, "LAUNCHER_SYNC failed: " + e.getMessage());
        }
    }

    private Socket connectOverLocalWifi(String host, int port) throws IOException {
        return connectOverLocalWifi(this, host, port);
    }

    static Socket connectOverLocalWifi(Context context, String host, int port) throws IOException {
        InetAddress target = InetAddress.getByName(host);
        int bestPrefix = -1;
        ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        Network subnetNet = null;
        Network anyWifiNet = null;
        InetAddress anyWifiAddr = null;
        boolean vpnActive = false;
        StringBuilder seen = new StringBuilder();

        if (cm != null) {
            Network[] nets = cm.getAllNetworks();
            if (nets != null) {
                for (Network net : nets) {
                    NetworkCapabilities caps = cm.getNetworkCapabilities(net);
                    LinkProperties lp = cm.getLinkProperties(net);
                    if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) vpnActive = true;
                    boolean isWifi = caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
                    if (lp != null) {
                        for (LinkAddress la : lp.getLinkAddresses()) {
                            InetAddress addr = la.getAddress();
                            if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                                String ip = addr.getHostAddress();
                                if (seen.length() > 0) seen.append(", ");
                                seen.append(lp.getInterfaceName()).append("=").append(ip);
                                if (isWifi && anyWifiAddr == null) anyWifiAddr = addr;
                                int bits = la.getPrefixLength();
                                if (isWifi && bits > bestPrefix && sameSubnet(addr, target, bits)) {
                                    subnetNet = net;
                                    bestPrefix = bits;
                                }
                            }
                        }
                    }
                    if (isWifi && anyWifiNet == null) anyWifiNet = net;
                }
            }
        }

        // A dongle can occupy the Wi-Fi network while the car is on our hotspot.
        // Prefer a matching local interface over an unrelated Wi-Fi network.
        InetAddress localMatch = findLocalIpv4ForPrefix(target);
        Network chosenNet = subnetNet != null ? subnetNet : (localMatch == null ? anyWifiNet : null);
        IOException firstErr = null;
        boolean hitVpnEperm = false;
        if (chosenNet != null) {
            Socket s = new Socket();
            try {
                s.setTcpNoDelay(true);
                chosenNet.bindSocket(s);
                s.connect(new InetSocketAddress(host, port), 5000);
                return s;
            } catch (IOException e) {
                firstErr = e;
                String em = e.getMessage();
                if (em != null && (em.contains("EPERM") || em.contains("Operation not permitted"))) hitVpnEperm = true;
                closeQuietly(s);
            }
        }

        if (localMatch == null && hitVpnEperm) localMatch = anyWifiAddr;
        if (localMatch != null) {
            Socket s = new Socket();
            try {
                s.setTcpNoDelay(true);
                s.bind(new InetSocketAddress(localMatch, 0));
                s.connect(new InetSocketAddress(host, port), 5000);
                return s;
            } catch (IOException e) {
                if (firstErr == null || !hitVpnEperm) firstErr = e;
                closeQuietly(s);
            }
        }

        // If a VPN (e.g. Tailscale) returned EPERM on bindSocket, try a direct LAN connect
        // ONLY for private RFC1918 addresses (works when the VPN has "Allow local network access" ON).
        if (hitVpnEperm && target.isSiteLocalAddress()) {
            Socket s = new Socket();
            try {
                s.setTcpNoDelay(true);
                s.connect(new InetSocketAddress(host, port), 4000);
                return s;
            } catch (IOException e) {
                closeQuietly(s);
            }
        }

        if (hitVpnEperm && vpnActive) {
            String info = seen.length() > 0 ? " [ifaces: " + seen + "]" : "";
            throw new IOException(
                "VPN (Tailscale) blocked local Wi-Fi (EPERM). Exclude Hackura Launcher in Tailscale Split Tunneling or pause VPN." + info,
                firstErr);
        }

        // No unbound retry: Android may use mobile data or a VPN by default.
        if (firstErr == null) throw new IOException("No Wi-Fi or Wi-Fi Direct route to the receiver");

        String info = seen.length() > 0 ? " [ifaces: " + seen + "]" : " [no local IPv4 wifi/p2p found]";
        throw new IOException(firstErr.getMessage() + info, firstErr);
    }

    private static boolean sameSubnet(InetAddress local, InetAddress target, int bits) {
        if (!(local instanceof Inet4Address) || !(target instanceof Inet4Address)
                || bits < 1 || bits > 32 || local.equals(target)) return false;
        byte[] a = local.getAddress(), b = target.getAddress();
        for (int i = 0; i * 8 < bits; i++) {
            int mask = 0xff << Math.max(0, 8 - (bits - i * 8));
            if ((a[i] & mask) != (b[i] & mask)) return false;
        }
        return true;
    }

    // Some Wi-Fi Direct interfaces are absent from ConnectivityManager.
    private static InetAddress findLocalIpv4ForPrefix(InetAddress target) {
        InetAddress best = null;
        int bestBits = -1;
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                String name = ni.getName();
                if (!(name.startsWith("wlan") || name.startsWith("p2p") || name.startsWith("swlan") || name.startsWith("ap"))
                        || !ni.isUp() || ni.isLoopback()) continue;
                for (java.net.InterfaceAddress link : ni.getInterfaceAddresses()) {
                    int bits = link.getNetworkPrefixLength();
                    InetAddress local = link.getAddress();
                    if (bits > bestBits && sameSubnet(local, target, bits)) {
                        bestBits = bits;
                        best = local;
                    }
                }
            }
        } catch (Exception ignored) { }
        return best;
    }

    private void startPingThread() {
        stopPingThread();
        pingThread = new Thread(new Runnable() {
            @Override public void run() {
                while (!stopping && outStream != null) {
                    try {
                        Thread.sleep(4000);
                        if (!stopping && outStream != null) {
                            sendPacket(TYPE_PING,null);
                            String community=CommunityClient.poll(CastService.this);
                            if (community!=null) sendPacket(TYPE_DIAG_CMD,community.getBytes("UTF-8"));
                        }
                    } catch (InterruptedException e) {
                        break;
                    } catch (IOException e) {
                        break;
                    }
                }
            }
        }, "HackuraCast-Ping");
        pingThread.setDaemon(true);
        pingThread.start();
    }

    private void stopPingThread() {
        Thread pt = pingThread;
        pingThread = null;
        if (pt != null) pt.interrupt();
    }

    private void startAudioCapture(MediaProjection mp) {
        try {
            AudioPlaybackCaptureConfiguration config = new AudioPlaybackCaptureConfiguration.Builder(mp)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build();
            AudioFormat af = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(48000)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build();
            int minBuf = AudioRecord.getMinBufferSize(48000, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            final int chunkSize = Math.max(minBuf, 7680);
            final AudioRecord rec = new AudioRecord.Builder()
                .setAudioFormat(af)
                .setBufferSizeInBytes(chunkSize * 2)
                .setAudioPlaybackCaptureConfig(config)
                .build();
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                rec.release();
                return;
            }
            audioRecord = rec;
            rec.startRecording();
            audioThread = new Thread(new Runnable() {
                @Override public void run() {
                    byte[] pcm = new byte[chunkSize];
                    while (!stopping) {
                        int n = rec.read(pcm, 0, pcm.length);
                        if (n > 0) {
                            byte[] copy = (n == pcm.length) ? pcm.clone() : java.util.Arrays.copyOf(pcm, n);
                            try { sendPacket(TYPE_AUDIO, copy); } catch (IOException e) { break; }
                        } else if (n < 0) break;
                    }
                }
            }, "HackuraCast-Audio");
            audioThread.setDaemon(true);
            audioThread.start();
        } catch (Exception e) {
            Log.w(TAG, "Direct audio unavailable: " + e.getMessage());
        }
    }

    /** How this phone reaches the car: 1 shared Wi-Fi, 2 this phone's hotspot, 3 Wi-Fi Direct, 0 unknown. No address leaves this method. */
    static int carNetwork(Context c) throws IOException {
        Socket link = carLink;
        InetAddress local = link == null || !link.isConnected() ? null : link.getLocalAddress();
        java.net.NetworkInterface nic = local == null ? null : java.net.NetworkInterface.getByInetAddress(local);
        if (nic == null) return 0;
        if (nic.getName().startsWith("p2p")) return 3;
        ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
        for (Network n : cm.getAllNetworks()) {
            android.net.LinkProperties lp = cm.getLinkProperties(n);
            if (lp != null && nic.getName().equals(lp.getInterfaceName())) return 1;
        }
        return 2;
    }

    private void sendDue(FrameDelay held, MediaCodec enc) throws IOException {
        while (true) {
            if (held.catchUp(SystemClock.elapsedRealtime())) {
                Log.i(TAG, "VIDEO_CATCH_UP");
                android.os.Bundle ask = new android.os.Bundle();
                ask.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
                try { enc.setParameters(ask); } catch (IllegalStateException ignored) { }
            }
            if (held.jumps > 0) { CommunityClient.videoLate(held.jumps); held.jumps = 0; }
            FrameDelay.Packet p = held.poll(SystemClock.elapsedRealtime());
            if (p == null) return;
            sendPacket(p.type, p.data);
        }
    }

    private void sendPacket(int type, byte[] payload) throws IOException {
        DataOutputStream dos = outStream;
        if (dos == null) throw new IOException("Socket closed");
        int len = payload == null ? 0 : payload.length;
        synchronized (writeLock) {
            dos.writeByte(type);
            dos.writeInt(len);
            if (len > 0) dos.write(payload);
            dos.flush();
        }
    }

    /** The media key goes to whatever player the phone considers active, as a headset button would. */
    static void sendPhoneMediaKey(Context c, int key) {
        android.media.AudioManager am = (android.media.AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        am.dispatchMediaKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, key));
        am.dispatchMediaKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, key));
    }

    /**
     * Android 11+ gives a foreground service the microphone only when it declares it. Android refuses it when the
     * service was started with the app closed: then the caller starts without the microphone, as before.
     */
    private boolean startForegroundWithMic(Notification notif) {
        if (Build.VERSION.SDK_INT < 30
                || checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) return false;
        try {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK | ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "Foreground microphone refused: " + e.getClass().getSimpleName());
            return false;
        }
    }

    private void startVoiceOnMainThread() {
        final CarBrowserPresentation p = browserPresentation;
        if (p == null) return;
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            p.setVoiceStatus("Enable Mic permission in Hackura Launcher on phone");
            mainHandler.postDelayed(new Runnable() { @Override public void run() { if (browserPresentation != null) browserPresentation.setVoiceStatus(null); } }, 3500);
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            p.setVoiceStatus("Speech recognition unavailable on phone");
            mainHandler.postDelayed(new Runnable() { @Override public void run() { if (browserPresentation != null) browserPresentation.setVoiceStatus(null); } }, 3000);
            return;
        }
        stopVoiceOnMainThread();
        try {
            SpeechRecognizer sr = SpeechRecognizer.createSpeechRecognizer(this);
            speechRecognizer = sr;
            sr.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle params) {
                    if (browserPresentation != null) browserPresentation.setVoiceStatus("Listening... speak now");
                }
                @Override public void onBeginningOfSpeech() {
                    if (browserPresentation != null) browserPresentation.setVoiceStatus("Hearing voice...");
                }
                @Override public void onRmsChanged(float rmsdB) { }
                @Override public void onBufferReceived(byte[] buffer) { }
                @Override public void onEndOfSpeech() {
                    if (browserPresentation != null) browserPresentation.setVoiceStatus("Transcribing...");
                }
                @Override public void onError(int error) {
                    if (browserPresentation != null) {
                        browserPresentation.resumeAfterVoice();
                        browserPresentation.setVoiceStatus(error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                            ? "Didn't catch that. Try again"
                            : error == SpeechRecognizer.ERROR_AUDIO || error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
                            ? "Open Hackura Launcher on the phone once to allow the microphone"
                            : "Voice error (" + error + ") — try Voice on phone");
                        mainHandler.postDelayed(new Runnable() {
                            @Override public void run() { if (browserPresentation != null) browserPresentation.setVoiceStatus(null); }
                        }, 2500);
                    }
                    stopVoiceOnMainThread();
                }
                @Override public void onResults(Bundle results) {
                    java.util.ArrayList<String> list = results != null ? results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) : null;
                    String text = (list != null && !list.isEmpty()) ? list.get(0) : "";
                    if (browserPresentation != null) browserPresentation.onVoiceTranscript(text);
                    stopVoiceOnMainThread();
                }
                @Override public void onPartialResults(Bundle partialResults) {
                    java.util.ArrayList<String> list = partialResults != null ? partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) : null;
                    if (list != null && !list.isEmpty() && browserPresentation != null) {
                        browserPresentation.setVoiceStatus("\"" + list.get(0) + "\"");
                    }
                }
                @Override public void onEvent(int eventType, Bundle params) { }
            });
            Intent rec = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            rec.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            rec.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            rec.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
            p.setVoiceStatus("Listening... speak now");
            startForegroundWithMic(buildNotification("Car Browser: listening"));
            p.pauseForVoice();
            sr.startListening(rec);
        } catch (Exception e) {
            p.setVoiceStatus("Voice failed: " + e.getMessage());
            mainHandler.postDelayed(new Runnable() { @Override public void run() { if (browserPresentation != null) browserPresentation.setVoiceStatus(null); } }, 3000);
            stopVoiceOnMainThread();
        }
    }

    private void stopVoiceOnMainThread() {
        SpeechRecognizer sr = speechRecognizer;
        speechRecognizer = null;
        if (sr != null) {
            try { sr.cancel(); } catch (Exception ignored) { }
            try { sr.destroy(); } catch (Exception ignored) { }
        }
    }

    private void acquireWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) return;
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HackuraCast:Stream");
            wakeLock.acquire(4 * 60 * 60 * 1000L);
        }
    }

    private void releaseWakeLock() {
        PowerManager.WakeLock wl = wakeLock;
        wakeLock = null;
        if (wl != null && wl.isHeld()) { try { wl.release(); } catch (Exception ignored) { } }
    }

    private void stopCast(String msg) {
        lastStatus = msg;
        stopping = true;
        sessionThread = null;
        stopCastInternal();
        isRunning = false;
        activeMode = MODE_NONE;
        broadcastState(false, MODE_NONE, msg);
    }

    private synchronized void stopCastInternal() {
        stopping = true;
        stopPingThread();
        destroyBrowserSession();
        AudioRecord ar = audioRecord;
        audioRecord = null;
        if (ar != null) {
            try { ar.stop(); } catch (Exception ignored) { }
            try { ar.release(); } catch (Exception ignored) { }
        }
        MediaProjection mp = projection;
        projection = null;
        if (mp != null) { try { mp.stop(); } catch (Exception ignored) { } }
        outStream = null;
        closeQuietly(socket);
        socket = null;
        if (otaBusy) {
            otaBusy = false;
            otaStatus = "Vehicle connection ended during update transfer.";
        }
        VehicleDiagClient.onDisconnected();
        releaseWakeLock();
    }

    private void broadcastState(boolean running, int mode, String msg) {
        lastStatus = msg;
        Intent i = new Intent(ACTION_STATE);
        i.setPackage(getPackageName());
        i.putExtra(EXTRA_RUNNING, running);
        i.putExtra(EXTRA_MODE, mode);
        i.putExtra(EXTRA_MESSAGE, msg);
        sendBroadcast(i);
    }

    private void ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Hackura Launcher", NotificationManager.IMPORTANCE_LOW);
            nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(String text) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent piOpen = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, CastService.class).setAction(ACTION_STOP);
        PendingIntent piStop = PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
            ? new Notification.Builder(this, CHANNEL_ID)
            : new Notification.Builder(this);
        return b.setContentTitle("Hackura Launcher")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(piOpen)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", piStop)
            .setOngoing(true)
            .build();
    }

    private void updateNotification(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        nm.notify(NOTIF_ID, buildNotification(text));
    }

    private static void closeQuietly(Socket s) {
        if (s != null) { try { s.close(); } catch (IOException ignored) { } }
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onDestroy() {
        stopCastInternal();
        mediaTxExecutor.shutdownNow();
        isRunning = false;
        activeMode = MODE_NONE;
        super.onDestroy();
    }
}
