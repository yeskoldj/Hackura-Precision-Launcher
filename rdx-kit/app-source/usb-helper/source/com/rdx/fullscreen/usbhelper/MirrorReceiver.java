package com.rdx.fullscreen.usbhelper;

import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.Enumeration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Bidirectional TCP H.264 + Standby Launcher Control receiver running inside Hackura's overlay.
 *
 * Wire protocol ("HKMR" v1, TCP port 5299):
 *   Handshake (12 bytes):
 *     magic='HKMR', version=1, width, height, flags (bit0=audio, bit1=fill, bit2=standby)
 *   Client -> Server packets ([1B type][4B len][payload]):
 *     1=H264_CONFIG, 2=H264_FRAME, 3=PCM16_AUDIO, 4=PING, 5=STOP,
 *     6=LAUNCHER_SYNC (UTF-8 JSON), 7=STREAM_START (6B: w,h,flags), 8=STREAM_STOP (return to standby)
 *   Server -> Client control bytes:
 *     0x10=STOP_DISCONNECT, 0x12+int16=SCROLL, 0x13=BACK,
 *     0x14/0x15/0x16+uint16+uint16=TOUCH_DOWN/MOVE/UP,
 *     0x17+uint16_len+utf8_url=OPEN_APP, 0x18=RETURN_STANDBY
 */
public final class MirrorReceiver {
    public static final int PORT = 5299;
    public static final int DISCOVERY_PORT = 5298;
    public static final String DISCOVERY_REQ = "HKMR_DISCOVER";
    public static final String DISCOVERY_PREFIX = "HKMR_HERE|";
    public static final int MAGIC = 0x484B4D52; // "HKMR"
    public static final int VERSION = 1;
    public static final int FLAG_AUDIO = 1;
    public static final int FLAG_FILL = 2;
    public static final int FLAG_STANDBY = 4;

    public static final int TYPE_CONFIG = 1;
    public static final int TYPE_VIDEO = 2;
    public static final int TYPE_AUDIO = 3;
    public static final int TYPE_PING = 4;
    public static final int TYPE_STOP = 5;
    public static final int TYPE_LAUNCHER_SYNC = 6;
    public static final int TYPE_STREAM_START = 7;
    public static final int TYPE_STREAM_STOP = 8;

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
    public static final int CTRL_ASK_WELCOME = 0x1e; // + 1 byte: style
    /** + 1 byte with the high bit set, so a phone that does not know it skips both. */
    public static final int CTRL_CAR_VERSION = 0x1f;
    public static final int TYPE_WELCOME = 10;
    /** Map button in the phone's toolbar: turn the split screen on or off. No payload. */
    public static final int TYPE_SPLIT = 11;
    /** Car Browser media metadata JSON (title, artist, album, source, state, duration, position) for MID/HUD & launcher. */
    public static final int TYPE_MEDIA_META = 12;
    /** + 1 byte: 0x80 | 1 when only the first 1280 columns of the picture are visible. */
    public static final int CTRL_SPLIT = 0x20;
    /** Vehicle OTA over Wi-Fi (Standby TCP 5299): phone streams APK in 64 KB chunks with SHA-256 verification. */
    public static final int TYPE_OTA_START = 13;
    public static final int TYPE_OTA_CHUNK = 14;
    public static final int TYPE_OTA_FINISH = 15;
    /** Server -> Client OTA status: [0x22][1B code: 0=progress,1=ok,2=err][2B utf8_len][utf8_msg]. */
    public static final int CTRL_OTA_STATUS = 0x22;
    /** Continuous Diagnostic Recording Wi-Fi control over the TCP 5299 link (the link itself is not authenticated yet). */
    public static final int TYPE_DIAG_CMD = 16;
    /** Server -> Client diagnostic metadata JSON: [0x23][4B big-endian len][utf8_json]. */
    public static final int CTRL_DIAG_META = 0x23;
    /** Server -> Client diagnostic ZIP stream chunk: [0x24][4B big-endian len][raw_bytes]. */
    public static final int CTRL_DIAG_CHUNK = 0x24;
    public static final int OTA_STATUS_PROGRESS = 0;
    public static final int OTA_STATUS_OK = 1;
    public static final int OTA_STATUS_ERR = 2;

    private static final int MAX_PACKET_BYTES = 2 * 1024 * 1024;
    private static final String TAG = "RDX.MIRROR";

    public interface Host {
        void onPhoneConnectionChanged(boolean connected);
        void onLauncherConfigSync(String json);
        boolean saveWallpaper(int driver,byte[] data);
        boolean saveWelcome(int style, byte[] data);
        int appVersion();
        void onMirrorStart(int width, int height, boolean fill, SurfaceCallback callback);
        void onMirrorStop(boolean keepLauncherOpen);
        void onMirrorFormat(int width, int height);
        void onSplitToggle();
        void onMediaMeta(String json);
        java.io.File otaStagingDir();
        String onOtaStaged(java.io.File apkFile, String expectedSha256);
        void onDiagCommand(String json, Object session);
    }

    public interface SurfaceCallback {
        void onSurfaceReady(Surface surface);
    }

    private final Host host;
    private final WallpaperGrant photoGrant=new WallpaperGrant();
    boolean allowWallpaper(int driver) {
        Socket client=activeClient;
        if(client==null || client.isClosed() || !clientConnected || streamActive) return false;
        photoGrant.allow(client,driver,SystemClock.elapsedRealtime());
        enqueueControl(new byte[]{0x19});
        return true;
    }
    /** Style asked from the phone and not received yet; a pack nobody asked for is ignored. */
    private volatile int askedWelcome;
    void askWelcome(int style) {
        if (!clientConnected || streamActive) return;
        askedWelcome = style;
        enqueueControl(new byte[] { (byte) CTRL_ASK_WELCOME, (byte) style });
    }
    void cancelWallpaper() { photoGrant.clear(); }
    /** A packet and the connection it was meant for: it is never written to another one. */
    private static final class Outgoing {
        final Object session; final byte[] data;
        final boolean mustArrive; // a piece of a diagnostic download: never dropped to make room
        Outgoing(Object session, byte[] data, boolean mustArrive) { this.session = session; this.data = data; this.mustArrive = mustArrive; }
    }
    private final ArrayBlockingQueue<Outgoing> ctrlQueue = new ArrayBlockingQueue<Outgoing>(64);
    private volatile boolean stopping;
    private volatile ServerSocket serverSocket;
    private volatile DatagramSocket discoverySocket;
    private volatile Socket activeClient;
    private final Object ctrlOutLock = new Object();
    private volatile AudioTrack activeAudioTrack;
    private volatile float castGain=1f;
    void setCastGain(float gain) {
        castGain=Math.max(0f,Math.min(1f,gain));
        AudioTrack t=activeAudioTrack;
        if(t!=null) { try { t.setVolume(castGain); } catch (RuntimeException ignored) { } }
    }
    boolean listening() {
        ServerSocket server=serverSocket;
        return server!=null && !server.isClosed() && server.isBound();
    }
    void retryStandby() {
        // A plain disconnect lets Cast's standby loop reconnect. CTRL_STOP would stop the service.
        Socket client=activeClient;
        if(client!=null && !streamActive) closeQuietly(client);
    }
    private volatile boolean clientConnected;
    private volatile boolean standbyClient;
    private volatile boolean streamActive;
    private Thread acceptThread;
    private Thread ctrlTxThread;
    private Thread discoveryThread;

    public MirrorReceiver(Host host) {
        this.host = host;
    }

    /** The phone runs Standby with the Car Browser, not Screen Mirror. */
    public boolean isStandby() { return standbyClient; }
    public boolean isPhoneConnected() {
        return clientConnected;
    }

    public boolean isStreaming() {
        return streamActive;
    }

    public synchronized void start() {
        if (acceptThread != null) return;
        stopping = false;
        acceptThread = new Thread(new Runnable() {
            @Override public void run() { acceptLoop(); }
        }, "RDX-mirror-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        ctrlTxThread = new Thread(new Runnable() {
            @Override public void run() { ctrlTxLoop(); }
        }, "RDX-mirror-ctrl-tx");
        ctrlTxThread.setDaemon(true);
        ctrlTxThread.start();
        discoveryThread = new Thread(new Runnable() {
            @Override public void run() { discoveryLoop(); }
        }, "RDX-mirror-discover");
        discoveryThread.setDaemon(true);
        discoveryThread.start();
    }

    private void ctrlTxLoop() {
        while (!stopping) {
            try {
                Outgoing pkt = ctrlQueue.poll(250, TimeUnit.MILLISECONDS);
                if (pkt == null) continue;
                Socket s = activeClient;
                if (s == null || s != pkt.session || s.isClosed()) continue;
                try {
                    synchronized (ctrlOutLock) {
                        OutputStream out = s.getOutputStream();
                        out.write(pkt.data);
                        out.flush();
                    }
                } catch (IOException ignored) { }
            } catch (InterruptedException e) {
                if (stopping) break;
            }
        }
    }

    /** Returns phone to low-power Standby (stops video encoding) while keeping the TCP link alive. */
    public void sendReturnStandby() {
        enqueueControl(new byte[] { (byte) CTRL_RETURN_STANDBY });
    }

    /** Requests the connected phone in Standby (or streaming) to open a specific app URL. */
    /** Shows again the app the phone keeps open; an empty address means "the current one" (phone 4.7+). */
    public void sendResumeApp() {
        enqueueControl(new byte[] { (byte) CTRL_OPEN_APP, 0, 0 });
    }
    public void sendOpenApp(String url) {
        if (url == null || url.isEmpty()) return;
        try {
            byte[] utf8 = url.getBytes("UTF-8");
            if (utf8.length > 4096) return;
            byte[] pkt = new byte[3 + utf8.length];
            pkt[0] = (byte) CTRL_OPEN_APP;
            pkt[1] = (byte) ((utf8.length >> 8) & 0xFF);
            pkt[2] = (byte) (utf8.length & 0xFF);
            System.arraycopy(utf8, 0, pkt, 3, utf8.length);
            enqueueControl(pkt);
        } catch (Exception ignored) { }
    }

    /** Hard-stops and disconnects the client. */
    public void stopActiveSession() {
        final Socket s = activeClient;
        if (s == null) return;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    synchronized (ctrlOutLock) {
                        OutputStream out = s.getOutputStream();
                        out.write(CTRL_STOP_FROM_CAR);
                        out.flush();
                    }
                } catch (IOException ignored) { }
                closeQuietly(s);
            }
        }, "RDX-mirror-stop").start();
    }

    /** Steering-wheel media key for the video on screen. Older phone apps ignore it. */
    public void sendMediaKey(int keyCode) {
        enqueueControl(new byte[] { (byte) CTRL_MEDIA_KEY, (byte) keyCode });
    }

    /** Talk button while a car app is on screen: voice search inside that app. */
    public void sendVoice() {
        enqueueControl(new byte[] { (byte) CTRL_VOICE });
    }

    public void sendSplit(boolean on, int width) {
        enqueueControl(new byte[] { (byte) CTRL_SPLIT, (byte) CockpitLogic.splitByte(on, width) });
    }

    public void sendBack() {
        enqueueControl(new byte[] { (byte) CTRL_BACK });
    }

    public void sendTouch(int ctrlType, int normX, int normY) {
        int x = Math.max(0, Math.min(10000, normX));
        int y = Math.max(0, Math.min(10000, normY));
        enqueueControl(new byte[] {
            (byte) ctrlType,
            (byte) ((x >> 8) & 0xFF), (byte) (x & 0xFF),
            (byte) ((y >> 8) & 0xFF), (byte) (y & 0xFF)
        });
    }

    public void sendScroll(int dy) {
        int v = Math.max(-32000, Math.min(32000, dy));
        enqueueControl(new byte[] {
            (byte) CTRL_SCROLL,
            (byte) ((v >> 8) & 0xFF), (byte) (v & 0xFF)
        });
    }

    public void sendOtaStatus(int code, String message) {
        try {
            byte[] utf8 = (message == null ? "" : message).getBytes("UTF-8");
            int len = Math.min(utf8.length, 512);
            byte[] pkt = new byte[4 + len];
            pkt[0] = (byte) CTRL_OTA_STATUS;
            pkt[1] = (byte) (code & 0xFF);
            pkt[2] = (byte) ((len >> 8) & 0xFF);
            pkt[3] = (byte) (len & 0xFF);
            if (len > 0) System.arraycopy(utf8, 0, pkt, 4, len);
            enqueueControl(pkt);
        } catch (Exception ignored) { }
    }

    /** False once another phone replaced the connection a diagnostic reply belongs to. */
    boolean isCurrent(Object session) { return session != null && activeClient == session; }

    /** Reliably sends a framed diagnostic metadata JSON packet (4B big-endian len) without dropping chunks. */
    boolean sendDiagMeta(String json, Object session) {
        try {
            byte[] utf8 = (json == null ? "{}" : json).getBytes("UTF-8");
            byte[] pkt = new byte[5 + utf8.length];
            pkt[0] = (byte) CTRL_DIAG_META;
            pkt[1] = (byte) ((utf8.length >>> 24) & 0xFF);
            pkt[2] = (byte) ((utf8.length >>> 16) & 0xFF);
            pkt[3] = (byte) ((utf8.length >>> 8) & 0xFF);
            pkt[4] = (byte) (utf8.length & 0xFF);
            if (utf8.length > 0) System.arraycopy(utf8, 0, pkt, 5, utf8.length);
            return enqueueControlBlocking(pkt, session);
        } catch (Exception e) {
            return false;
        }
    }

    /** Reliably sends a framed diagnostic ZIP chunk without silently dropping bytes under backpressure. */
    boolean sendDiagChunk(byte[] buf, int off, int len, Object session) {
        if (buf == null || len <= 0) return true;
        byte[] pkt = new byte[5 + len];
        pkt[0] = (byte) CTRL_DIAG_CHUNK;
        pkt[1] = (byte) ((len >>> 24) & 0xFF);
        pkt[2] = (byte) ((len >>> 16) & 0xFF);
        pkt[3] = (byte) ((len >>> 8) & 0xFF);
        pkt[4] = (byte) (len & 0xFF);
        System.arraycopy(buf, off, pkt, 5, len);
        return enqueueControlBlocking(pkt, session);
    }

    private boolean enqueueControlBlocking(byte[] data, Object session) {
        if (session == null || activeClient != session || stopping) return false;
        try {
            return ctrlQueue.offer(new Outgoing(session, data, true), 5000L, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            return false;
        }
    }

    private void enqueueControl(byte[] data) {
        Socket client = activeClient;
        if (client == null) return;
        Outgoing pkt = new Outgoing(client, data, false);
        if (ctrlQueue.offer(pkt)) return;
        for (Outgoing old : ctrlQueue) if (!old.mustArrive && ctrlQueue.remove(old)) break;
        ctrlQueue.offer(pkt);
    }

    public synchronized void stop() {
        stopping = true;
        ctrlQueue.clear();
        stopActiveSession();
        ServerSocket ss = serverSocket;
        serverSocket = null;
        if (ss != null) {
            try { ss.close(); } catch (IOException ignored) { }
        }
        DatagramSocket ds = discoverySocket;
        discoverySocket = null;
        if (ds != null) {
            try { ds.close(); } catch (Exception ignored) { }
        }
        Thread dt = discoveryThread;
        discoveryThread = null;
        if (dt != null) dt.interrupt();
        Thread ct = ctrlTxThread;
        ctrlTxThread = null;
        if (ct != null) ct.interrupt();
        Thread t = acceptThread;
        acceptThread = null;
        if (t != null) {
            t.interrupt();
            try { t.join(1000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }

    /** Returns the best local IPv4 address for the RDX (prefers wlan0/p2p/eth0), or empty string. */
    public static String getPrimaryLocalIp() {
        String best = "";
        int bestScore = 99;
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                String name = ni.getName() != null ? ni.getName().toLowerCase() : "";
                int score = 10;
                if (name.startsWith("wlan")) score = 1;
                else if (name.startsWith("p2p")) score = 2;
                else if (name.startsWith("eth") || name.startsWith("rndis") || name.startsWith("usb")) score = 3;
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (!(a instanceof Inet4Address) || a.isLoopbackAddress()) continue;
                    String ip = a.getHostAddress();
                    if (ip == null || ip.startsWith("127.") || ip.startsWith("169.254.")) continue;
                    if (score < bestScore) {
                        bestScore = score;
                        best = ip;
                    }
                }
            }
        } catch (Exception ignored) { }
        return best;
    }

    /** Returns a compact summary of all non-loopback IPv4 interfaces on the RDX (e.g. "wlan0 192.168.1.45  ·  p2p0 192.168.49.1"). */
    public static String getAllLocalIpsSummary() {
        StringBuilder sb = new StringBuilder();
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (!(a instanceof Inet4Address) || a.isLoopbackAddress()) continue;
                    String ip = a.getHostAddress();
                    if (ip == null || ip.startsWith("127.")) continue;
                    if (sb.length() > 0) sb.append("  \u00B7  ");
                    sb.append(ni.getName()).append(" ").append(ip);
                }
            }
        } catch (Exception ignored) { }
        return sb.toString();
    }

    private static String pickIpMatchingSender(InetAddress sender) {
        if (sender instanceof Inet4Address) {
            String sIp = sender.getHostAddress();
            if (sIp != null) {
                int lastDot = sIp.lastIndexOf('.');
                if (lastDot > 0) {
                    String prefix = sIp.substring(0, lastDot + 1);
                    try {
                        Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
                        while (ifaces != null && ifaces.hasMoreElements()) {
                            NetworkInterface ni = ifaces.nextElement();
                            if (!ni.isUp() || ni.isLoopback()) continue;
                            Enumeration<InetAddress> addrs = ni.getInetAddresses();
                            while (addrs.hasMoreElements()) {
                                InetAddress a = addrs.nextElement();
                                if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                                    String ip = a.getHostAddress();
                                    if (ip != null && ip.startsWith(prefix)) return ip;
                                }
                            }
                        }
                    } catch (Exception ignored) { }
                }
            }
        }
        return getPrimaryLocalIp();
    }

    private void discoveryLoop() {
        DatagramSocket ds = null;
        try {
            ds = new DatagramSocket(null);
            ds.setReuseAddress(true);
            ds.setBroadcast(true);
            ds.bind(new InetSocketAddress(DISCOVERY_PORT));
            discoverySocket = ds;
            Log.i(TAG, "MIRROR_DISCOVERY_LISTENING udp=" + DISCOVERY_PORT);
            byte[] buf = new byte[256];
            while (!stopping) {
                DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                try {
                    ds.receive(pkt);
                } catch (IOException e) {
                    if (stopping) break;
                    SystemClock.sleep(400);
                    continue;
                }
                String msg = new String(pkt.getData(), pkt.getOffset(), pkt.getLength(), "UTF-8").trim();
                if (!msg.startsWith(DISCOVERY_REQ)) continue;
                String myIp = pickIpMatchingSender(pkt.getAddress());
                if (myIp == null || myIp.isEmpty()) myIp = "192.168.49.1";
                String label="HKMR_DISCOVER|2".equals(msg) ? "Hackura" : "AcuraRDX";
                String replyStr = DISCOVERY_PREFIX + myIp + "|" + PORT + "|" + label;
                byte[] reply = replyStr.getBytes("UTF-8");
                try {
                    DatagramPacket out = new DatagramPacket(reply, reply.length, pkt.getAddress(), pkt.getPort());
                    ds.send(out);
                    Log.i(TAG, "MIRROR_DISCOVERY_REPLY to=" + pkt.getAddress().getHostAddress() + " ip=" + myIp);
                } catch (IOException ignored) { }
            }
        } catch (Exception e) {
            Log.w(TAG, "MIRROR_DISCOVERY_ERR " + e.getMessage());
        } finally {
            if (ds != null) { try { ds.close(); } catch (Exception ignored) { } }
            discoverySocket = null;
        }
    }

    private volatile Thread activeClientThread;

    private void acceptLoop() {
        ServerSocket ss = null;
        try {
            ss = new ServerSocket();
            ss.setReuseAddress(true);
            ss.setReceiveBufferSize(128 << 10); // small on purpose: what waits here is picture behind the sound
            ss.bind(new InetSocketAddress(PORT));
            serverSocket = ss;
            Log.i(TAG, "MIRROR_LISTENING port=" + PORT);
            while (!stopping) {
                final Socket client;
                try {
                    client = ss.accept();
                } catch (IOException e) {
                    if (stopping) break;
                    Log.w(TAG, "MIRROR_ACCEPT_ERR " + e.getMessage());
                    SystemClock.sleep(500);
                    continue;
                }
                if (greeting.incrementAndGet() > MAX_GREETING) {
                    greeting.decrementAndGet();
                    Log.w(TAG, "MIRROR_REFUSED too many connections without a handshake");
                    closeQuietly(client);
                    continue;
                }
                Thread ct = new Thread(new Runnable() {
                    @Override public void run() { handleClient(client); }
                }, "HackuraMirror-Client");
                ct.setDaemon(true);
                ct.start();
            }
        } catch (Exception e) {
            Log.e(TAG, "MIRROR_SERVER_ERR " + e);
        } finally {
            if (ss != null) { try { ss.close(); } catch (IOException ignored) { } }
            serverSocket = null;
            Log.i(TAG, "MIRROR_SERVER_STOPPED");
        }
    }

    /** Connections that have not completed the handshake yet. */
    private final java.util.concurrent.atomic.AtomicInteger greeting = new java.util.concurrent.atomic.AtomicInteger();
    private static final int MAX_GREETING = 4;
    private static final int GREETING_TIMEOUT_MS = 3000;
    private final Object replaceLock = new Object();
    /** The host shows, or was asked to show, the video of the current connection. */
    private volatile boolean layerShown;
    /** Which connection is current and what it asked of the screen change together. Host calls only post. */
    private final Object screenLock = new Object();

    /** Replaces the current phone, at once even if it is half open, so a reconnect never waits 30 s for it. */
    private boolean becomeActive(Socket client) {
        synchronized (replaceLock) {
            Socket prev = activeClient;
            Thread prevThread = activeClientThread;
            if (prev != null) {
                Log.i(TAG, "MIRROR_PREEMPT_STALE_CLIENT");
                closeQuietly(prev);
            }
            if (prevThread != null && prevThread.isAlive()) {
                try { prevThread.join(800); } catch (InterruptedException ignored) { }
            }
            if (stopping) return false;
            synchronized (screenLock) {
                if (layerShown) { layerShown = false; host.onMirrorStop(true); } // the old connection no longer touches the screen
                ctrlQueue.clear(); // nothing queued for the previous phone may reach this one
                streamActive = false;
                activeClient = client;
                activeClientThread = Thread.currentThread();
            }
            return true;
        }
    }

    private void handleClient(Socket client) {
        boolean greeted = false;
        MediaCodec codec = null;
        AudioTrack audioTrack = null;
        boolean audioEnabled = false;
        boolean hostStreaming = false;
        java.io.File otaPartFile = null;
        java.io.FileOutputStream otaOut = null;
        java.security.MessageDigest otaDigest = null;
        long otaExpectedBytes = 0L;
        long otaReceivedBytes = 0L;
        String otaExpectedSha = "";
        try {
            client.setTcpNoDelay(true);
            try { client.setKeepAlive(true); } catch (Exception ignored) { }
            client.setSoTimeout(GREETING_TIMEOUT_MS);
            DataInputStream in = new DataInputStream(new BufferedInputStream(client.getInputStream(), 65536));

            int magic = in.readInt();
            int version = in.readUnsignedShort();
            int width = in.readUnsignedShort();
            int height = in.readUnsignedShort();
            int flags = in.readUnsignedShort();
            if (magic != MAGIC || version != VERSION) {
                Log.w(TAG, "MIRROR_BAD_HANDSHAKE magic=0x" + Integer.toHexString(magic) + " ver=" + version);
                return;
            }
            boolean isStandby = (flags & FLAG_STANDBY) != 0;
            if (!isStandby && !validVideoSize(width, height)) return;
            greeted = true;
            greeting.decrementAndGet();
            // Only now: a stray or broken connection must not disconnect the phone in use.
            if (!becomeActive(client)) return;
            client.setSoTimeout(30000);
            audioEnabled = (flags & FLAG_AUDIO) != 0;
            boolean fillMode = (flags & FLAG_FILL) != 0;
            Log.i(TAG, "MIRROR_CONNECTED " + client.getRemoteSocketAddress()
                + " standby=" + isStandby + " " + width + "x" + height + " audio=" + audioEnabled + " fill=" + fillMode);
            synchronized (screenLock) {
                if (!inUse(client)) return;
                standbyClient = isStandby;
                clientConnected = true;
                host.onPhoneConnectionChanged(true);
            }

            askedWelcome = 0;
            if (isStandby) enqueueControl(new byte[] { (byte) CTRL_CAR_VERSION, (byte) (0x80 | Math.min(127, host.appVersion())) });

            if (!isStandby) {
                hostStreaming = true; // from here the host may show its layer: every exit must take it down
                codec = beginVideoStream(client, width, height, fillMode);
                if (codec == null || !startStreaming(client)) return;
            }

            byte[] pendingConfig = null;
            boolean configFed = false;
            int frames = 0;

            while (!stopping && !client.isClosed()) {
                int type;
                int len;
                try {
                    type = in.readUnsignedByte();
                    len = in.readInt();
                } catch (EOFException eof) {
                    Log.i(TAG, "MIRROR_EOF frames=" + frames);
                    break;
                }
                if (len < 0 || len > MAX_PACKET_BYTES) {
                    Log.w(TAG, "MIRROR_BAD_LEN type=" + type + " len=" + len);
                    break;
                }
                if(type==9 && len>WallpaperGrant.LIMIT) break;
                byte[] payload = len > 0 ? new byte[len] : null;
                if (payload != null) in.readFully(payload);
                if (!inUse(client)) break; // replaced: what was still buffered no longer counts

                if (type==9) {
                    int profile=photoGrant.take(client,len,SystemClock.elapsedRealtime());
                    boolean saved=profile>=0 && !hostStreaming && !stopping && host.saveWallpaper(profile,payload);
                    enqueueControl(new byte[]{(byte)(saved ? 0x1a : 0x1b)});
                    continue;
                }
                if (type == TYPE_WELCOME) {
                    int style = askedWelcome;
                    askedWelcome = 0;
                    if (style != 0 && !hostStreaming && !stopping) host.saveWelcome(style, payload);
                    continue;
                }
                if (type == TYPE_SPLIT) {
                    if (hostStreaming) host.onSplitToggle();
                    continue;
                }
                if (type == TYPE_MEDIA_META && payload != null) {
                    host.onMediaMeta(new String(payload, "UTF-8"));
                    continue;
                }
                if (type == TYPE_DIAG_CMD && payload != null) {
                    host.onDiagCommand(new String(payload, "UTF-8"), client);
                    continue;
                }
                if (type == TYPE_OTA_START && payload != null && payload.length >= 72) {
                    if (otaOut != null) { try { otaOut.close(); } catch (IOException ignored) { } otaOut = null; }
                    if (otaPartFile != null) { otaPartFile.delete(); otaPartFile = null; }
                    long totalBytes = ((long) (payload[0] & 0xFF) << 24)
                        | ((long) (payload[1] & 0xFF) << 16)
                        | ((long) (payload[2] & 0xFF) << 8)
                        | ((long) (payload[3] & 0xFF));
                    String sha = new String(payload, 8, 64, "US-ASCII").trim().toLowerCase(java.util.Locale.US);
                    java.io.File dir = host.otaStagingDir();
                    if (hostStreaming || dir == null || !dir.isDirectory() || totalBytes <= 0L || totalBytes > VehicleOtaManager.MAX_APK_BYTES) {
                        sendOtaStatus(OTA_STATUS_ERR, hostStreaming ? "Stop video stream before sending vehicle update." : "Vehicle OTA staging unavailable or APK too large.");
                        continue;
                    }
                    try {
                        otaPartFile = new java.io.File(dir, "update.apk.part");
                        if (otaPartFile.exists()) otaPartFile.delete();
                        otaOut = new java.io.FileOutputStream(otaPartFile);
                        otaDigest = java.security.MessageDigest.getInstance("SHA-256");
                        otaExpectedBytes = totalBytes;
                        otaReceivedBytes = 0L;
                        otaExpectedSha = sha;
                        Log.i(TAG, "OTA_RX_START bytes=" + totalBytes + " sha=" + sha);
                        sendOtaStatus(OTA_STATUS_PROGRESS, "Receiving update on vehicle...");
                    } catch (Exception ex) {
                        if (otaOut != null) { try { otaOut.close(); } catch (IOException ignored) { } otaOut = null; }
                        if (otaPartFile != null) { otaPartFile.delete(); otaPartFile = null; }
                        sendOtaStatus(OTA_STATUS_ERR, "Vehicle failed to open OTA staging file.");
                    }
                    continue;
                }
                if (type == TYPE_OTA_CHUNK && payload != null) {
                    if (otaOut != null && otaDigest != null) {
                        if (otaReceivedBytes + payload.length > otaExpectedBytes) {
                            try { otaOut.close(); } catch (IOException ignored) { }
                            otaOut = null;
                            if (otaPartFile != null) { otaPartFile.delete(); otaPartFile = null; }
                            sendOtaStatus(OTA_STATUS_ERR, "OTA transfer exceeded declared size.");
                            continue;
                        }
                        otaOut.write(payload);
                        otaDigest.update(payload);
                        otaReceivedBytes += payload.length;
                    }
                    continue;
                }
                if (type == TYPE_OTA_FINISH) {
                    if (otaOut == null || otaPartFile == null || otaDigest == null) {
                        sendOtaStatus(OTA_STATUS_ERR, "No active OTA transfer to finish.");
                        continue;
                    }
                    try {
                        otaOut.getFD().sync();
                        otaOut.close();
                    } catch (IOException ignored) { }
                    otaOut = null;
                    byte[] rawDigest = otaDigest.digest();
                    otaDigest = null;
                    StringBuilder hex = new StringBuilder(64);
                    for (int di = 0; di < rawDigest.length; di++) hex.append(String.format(java.util.Locale.US, "%02x", rawDigest[di] & 0xFF));
                    String actualSha = hex.toString();
                    if (otaReceivedBytes != otaExpectedBytes || (otaExpectedSha.length() == 64 && !otaExpectedSha.equals(actualSha))) {
                        otaPartFile.delete();
                        otaPartFile = null;
                        Log.w(TAG, "OTA_RX_MISMATCH got=" + otaReceivedBytes + "/" + otaExpectedBytes);
                        sendOtaStatus(OTA_STATUS_ERR, "Transfer checksum mismatch. Retry on stable Wi-Fi.");
                        continue;
                    }
                    java.io.File finalApk = new java.io.File(otaPartFile.getParentFile(), "update.apk");
                    if (finalApk.exists()) finalApk.delete();
                    if (!otaPartFile.renameTo(finalApk)) {
                        otaPartFile.delete();
                        otaPartFile = null;
                        sendOtaStatus(OTA_STATUS_ERR, "Failed finalizing staged APK on vehicle.");
                        continue;
                    }
                    otaPartFile = null;
                    String verdict = host.onOtaStaged(finalApk, actualSha);
                    if (verdict != null && verdict.startsWith("OK:")) {
                        sendOtaStatus(OTA_STATUS_OK, verdict.substring(3));
                    } else {
                        sendOtaStatus(OTA_STATUS_ERR, verdict != null && verdict.startsWith("ERR:") ? verdict.substring(4) : "Vehicle rejected update package.");
                    }
                    continue;
                }
                if (type == TYPE_STOP) {
                    Log.i(TAG, "MIRROR_CLIENT_STOP frames=" + frames);
                    break;
                } else if (type == TYPE_PING) {
                    continue;
                } else if (type == TYPE_LAUNCHER_SYNC && payload != null) {
                    String json = new String(payload, "UTF-8");
                    host.onLauncherConfigSync(json);
                } else if (type == TYPE_STREAM_START && payload != null && payload.length >= 6) {
                    int sw = ((payload[0] & 0xFF) << 8) | (payload[1] & 0xFF);
                    int sh = ((payload[2] & 0xFF) << 8) | (payload[3] & 0xFF);
                    int sf = ((payload[4] & 0xFF) << 8) | (payload[5] & 0xFF);
                    releaseCodec(codec); codec = null;
                    releaseAudio(audioTrack); audioTrack = null;
                    audioEnabled = (sf & FLAG_AUDIO) != 0;
                    boolean sFill = (sf & FLAG_FILL) != 0;
                    pendingConfig = null; configFed = false; frames = 0;
                    boolean validSize = validVideoSize(sw, sh);
                    if (!validSize) Log.w(TAG, "MIRROR_BAD_SIZE " + sw + "x" + sh);
                    if (validSize) {
                        hostStreaming = true;
                        codec = beginVideoStream(client, sw, sh, sFill);
                    }
                    if ((codec == null || !startStreaming(client)) && hostStreaming) {
                        hostStreaming = false;
                        hideLayer(client);
                    }
                } else if (type == TYPE_STREAM_STOP) {
                    releaseCodec(codec); codec = null;
                    releaseAudio(audioTrack); audioTrack = null;
                    pendingConfig = null; configFed = false;
                    if (hostStreaming) {
                        hostStreaming = false;
                        hideLayer(client);
                    }
                } else if (type == TYPE_CONFIG && payload != null && codec != null) {
                    pendingConfig = payload;
                    configFed = feedCodec(codec, payload, true);
                    Log.i(TAG, "MIRROR_CONFIG len=" + len + " fed=" + configFed);
                } else if (type == TYPE_VIDEO && payload != null && codec != null) {
                    if (!configFed && pendingConfig != null) {
                        configFed = feedCodec(codec, pendingConfig, true);
                    }
                    if (feedCodec(codec, payload, false)) frames++;
                    drainCodec(codec);
                } else if (type == TYPE_AUDIO && payload != null && audioEnabled && hostStreaming) {
                    if (audioTrack == null) {
                        audioTrack = openAudioTrack();
                        activeAudioTrack = audioTrack;
                        if (audioTrack != null) audioTrack.setVolume(castGain);
                    }
                    if (audioTrack != null) {
                        audioTrack.write(payload, 0, payload.length);
                    }
                }
            }
        } catch (Exception e) {
            if (!stopping) Log.w(TAG, "MIRROR_CLIENT_END " + e.getClass().getSimpleName() + ": " + e.getMessage());
        } finally {
            if (!greeted) greeting.decrementAndGet();
            if (otaOut != null) { try { otaOut.close(); } catch (IOException ignored) { } }
            if (otaPartFile != null) otaPartFile.delete();
            releaseCodec(codec);
            if (activeAudioTrack == audioTrack) activeAudioTrack = null;
            releaseAudio(audioTrack);
            closeQuietly(client);
            synchronized (screenLock) {
                if (activeClient == client) {
                    photoGrant.clear();
                    ctrlQueue.clear();
                    activeClient = null;
                    clientConnected = false;
                    streamActive = false;
                    if (hostStreaming) { layerShown = false; host.onMirrorStop(true); }
                    host.onPhoneConnectionChanged(false);
                } // else: becomeActive() already took the old video down for the new phone
            }
            Log.i(TAG, "MIRROR_SESSION_CLOSED");
        }
    }

    static boolean validVideoSize(int width, int height) {
        return width >= 160 && width <= 2560 && height >= 120 && height <= 1440;
    }

    /** becomeActive() closes the old connection first, then waits for its thread. */
    boolean currentSession(Object session) {
        return session != null && session == activeClient && !stopping && !((Socket)session).isClosed();
    }

    private boolean inUse(Socket client) { return activeClient == client && !client.isClosed(); }

    private boolean startStreaming(Socket client) {
        synchronized (screenLock) {
            if (!inUse(client)) return false;
            streamActive = true;
            return true;
        }
    }

    private void hideLayer(Socket client) {
        synchronized (screenLock) {
            if (activeClient != client) return;
            streamActive = false;
            layerShown = false;
            host.onMirrorStop(true);
        }
    }

    /** Null when the screen or decoder is not ready, or when another phone took over meanwhile. */
    private MediaCodec beginVideoStream(Socket client, int width, int height, boolean fillMode) throws InterruptedException {
        final Surface[] surfaceHolder = new Surface[1];
        final CountDownLatch latch = new CountDownLatch(1);
        SurfaceCallback ready = new SurfaceCallback() {
            @Override public void onSurfaceReady(Surface surface) {
                surfaceHolder[0] = surface;
                latch.countDown();
            }
        };
        synchronized (screenLock) {
            if (!inUse(client)) return null;
            layerShown = true;
            host.onMirrorStart(width, height, fillMode, ready);
        }
        for (int i = 0; i < 50 && inUse(client) && !latch.await(100, TimeUnit.MILLISECONDS); i++) { }
        if (!inUse(client)) return null;
        if (surfaceHolder[0] == null || !surfaceHolder[0].isValid()) {
            Log.w(TAG, "MIRROR_SURFACE_TIMEOUT");
            return null;
        }
        return openDecoder(width, height, surfaceHolder[0]);
    }

    private void releaseCodec(MediaCodec codec) {
        if (codec != null) {
            try { codec.stop(); } catch (Exception ignored) { }
            try { codec.release(); } catch (Exception ignored) { }
        }
    }

    private void releaseAudio(AudioTrack track) {
        if (track != null) {
            try { track.pause(); track.flush(); } catch (Exception ignored) { }
            try { track.release(); } catch (Exception ignored) { }
        }
    }

    private MediaCodec openDecoder(int width, int height, Surface surface) {
        String[] candidates = new String[] { "OMX.TI.DUCATI1.VIDEO.DECODER", null };
        for (int i = 0; i < candidates.length; i++) {
            MediaCodec mc = null;
            try {
                mc = candidates[i] != null
                    ? MediaCodec.createByCodecName(candidates[i])
                    : MediaCodec.createDecoderByType("video/avc");
                MediaFormat fmt = MediaFormat.createVideoFormat("video/avc", width, height);
                mc.configure(fmt, surface, null, 0);
                mc.start();
                Log.i(TAG, "MIRROR_DECODER_STARTED codec=" + mc.getName() + " " + width + "x" + height);
                return mc;
            } catch (Exception e) {
                Log.w(TAG, "MIRROR_DECODER_TRY_FAILED name=" + candidates[i] + " err=" + e.getMessage());
                if (mc != null) { try { mc.release(); } catch (Exception ignored) { } }
            }
        }
        return null;
    }

    private boolean feedCodec(MediaCodec codec, byte[] data, boolean isConfig) {
        try {
            int idx = -1;
            for (int tries = 0; tries < 8 && idx < 0 && !stopping; tries++) {
                idx = codec.dequeueInputBuffer(isConfig ? 50000 : 15000);
                if (idx < 0) drainCodec(codec);
            }
            if (idx < 0) return false;
            ByteBuffer buf = codec.getInputBuffer(idx);
            if (buf == null || buf.capacity() < data.length) {
                codec.queueInputBuffer(idx, 0, 0, 0, 0);
                return false;
            }
            buf.clear();
            buf.put(data);
            codec.queueInputBuffer(idx, 0, data.length,
                SystemClock.elapsedRealtime() * 1000L,
                isConfig ? MediaCodec.BUFFER_FLAG_CODEC_CONFIG : 0);
            return true;
        } catch (Exception e) {
            Log.w(TAG, "MIRROR_FEED_ERR " + e.getMessage());
            return false;
        }
    }

    private void drainCodec(MediaCodec codec) {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        for (int tries = 0; tries < 8; tries++) {
            int idx;
            try {
                idx = codec.dequeueOutputBuffer(info, 0);
            } catch (Exception e) {
                return;
            }
            if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                MediaFormat fmt = codec.getOutputFormat();
                int w = fmt.getInteger(MediaFormat.KEY_WIDTH);
                int h = fmt.getInteger(MediaFormat.KEY_HEIGHT);
                if (fmt.containsKey("crop-left") && fmt.containsKey("crop-right")) {
                    w = fmt.getInteger("crop-right") - fmt.getInteger("crop-left") + 1;
                }
                if (fmt.containsKey("crop-top") && fmt.containsKey("crop-bottom")) {
                    h = fmt.getInteger("crop-bottom") - fmt.getInteger("crop-top") + 1;
                }
                Log.i(TAG, "MIRROR_OUTPUT_FORMAT " + w + "x" + h);
                host.onMirrorFormat(w, h);
            } else if (idx >= 0) {
                try { codec.releaseOutputBuffer(idx, true); } catch (Exception ignored) { }
            } else {
                break;
            }
        }
    }

    private AudioTrack openAudioTrack() {
        try {
            int minBuf = AudioTrack.getMinBufferSize(48000, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
            int bufSize = Math.max(minBuf * 2, 16384);
            AudioTrack track = new AudioTrack(
                AudioManager.STREAM_MUSIC,
                48000,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufSize,
                AudioTrack.MODE_STREAM);
            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                track.release();
                return null;
            }
            track.play();
            Log.i(TAG, "MIRROR_AUDIO_STARTED 48000Hz stereo buf=" + bufSize);
            return track;
        } catch (Exception e) {
            Log.w(TAG, "MIRROR_AUDIO_ERR " + e.getMessage());
            return null;
        }
    }

    private static void closeQuietly(Socket s) {
        if (s != null) { try { s.close(); } catch (IOException ignored) { } }
    }
}
