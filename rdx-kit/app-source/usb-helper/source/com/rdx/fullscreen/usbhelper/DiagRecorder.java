package com.rdx.fullscreen.usbhelper;

import android.content.Context;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Asynchronous, buffered, crash-resilient Continuous Diagnostic Recorder for the Acura head unit.
 *
 * Performance guarantees (TI Jacinto 6 DRA75x / Android 5.1.1):
 * - Disabled by default (zero threads, zero buffers, zero disk writes when OFF).
 * - Non-blocking bounded queue (256 lines) so callers (UI, Audio, MediaCodec) NEVER block.
 * - Single THREAD_PRIORITY_LOWEST writer thread with 16 KB buffer flushed every 5 s (or on incident).
 * - Allowlisted logcat tags + 10 s /proc telemetry heartbeat + FreezeRecorder (T280) incident hooks.
 * - Strict privacy sanitizer blocks notification content, message bodies, credentials, and PII.
 */
final class DiagRecorder {

    private static volatile boolean metricsOnly;
    private static final String TAG = "RDX.DIAGREC";
    private static final int QUEUE_CAP = 256;
    private static final int PRE_CONTEXT_LINES = 20;
    private static final long FLUSH_INTERVAL_MS = 5000L;
    private static final long HEARTBEAT_INTERVAL_MS = 10000L;
    private static final long POST_INCIDENT_WINDOW_MS = 15000L;

    private static final Object LOCK = new Object();
    private static volatile boolean running = false;
    private static Context appCtx;
    private static File storageDir;
    private static final ArrayBlockingQueue<String> queue = new ArrayBlockingQueue<String>(QUEUE_CAP);
    private static final ArrayDeque<String> preRing = new ArrayDeque<String>(PRE_CONTEXT_LINES + 2);
    private static final AtomicLong droppedLines = new AtomicLong(0L);
    private static final AtomicInteger incidentSeq = new AtomicInteger(0);

    private static volatile String activeFileName = "";
    private static volatile long startedAtMs = 0L;
    private static volatile long bytesWrittenThisRun = 0L;
    private static volatile long postIncidentUntilMs = 0L;
    private static volatile boolean flushNow = false;
    private static volatile int sessionSegIndex = 0;
    private static volatile String sessionStamp = "";

    private static Thread writerThread;
    private static volatile Thread logcatThread;
    private static volatile Thread heartbeatThread;
    private static volatile java.lang.Process logcatProc;

    private DiagRecorder() { }

    static File storageDir(Context c) {
        if (c == null) return null;
        File dir = c.getApplicationContext().getExternalFilesDir("diag-recording");
        if (dir != null && !dir.isDirectory()) dir.mkdirs();
        return dir;
    }

    /** Idempotent boot/service hook: does nothing (zero threads, zero I/O) unless feature is enabled. */
    static void startIfEnabled(Context c, String reason) {
        if (c == null) return;
        Context app = c.getApplicationContext();
        if (!AppSettings.feature(app, AppSettings.CONTINUOUS_DIAG_REC)) return;
        start(app, reason);
    }

    static void setEnabled(Context c, boolean enabled, String reason) {
        if (c == null) return;
        Context app = c.getApplicationContext();
        if (!enabled && CommunityVehicle.active()) CommunityVehicle.decline(app);
        AppSettings.setFeature(app, AppSettings.CONTINUOUS_DIAG_REC, enabled);
        if (enabled) start(app, reason);
        else stop("toggle-off");
    }

    static boolean isRunning() {
        return running;
    }

    /** Counting for the numeric report without writing any file. */
    static boolean countsOnly() { return running && metricsOnly; }

    static void start(Context c, String reason) {
        synchronized (LOCK) {
            if (running) {
                enqueueDirect("EVENT", "REC_ALREADY_RUNNING reason=" + reason);
                return;
            }
            appCtx = c.getApplicationContext();
            metricsOnly = "community".equals(reason) && !AppSettings.feature(appCtx,AppSettings.CONTINUOUS_DIAG_REC) && CommunityVehicle.shareCode().isEmpty();
            if (metricsOnly) {
                running=true;
                startReaders();
                return;
            }
            storageDir = storageDir(appCtx);
            if (storageDir == null || !storageDir.isDirectory()) {
                Log.w(TAG, "DIAG_REC_NO_STORAGE");
                return;
            }
            int recovered = DiagRecorderLogic.recoverCrashSegments(storageDir);
            int limitMb = AppSettings.diagStorageLimitMb(appCtx);
            DiagRecorderLogic.enforceStorageCap(storageDir, (long) limitMb * 1024L * 1024L, null);

            running = true;
            startedAtMs = SystemClock.elapsedRealtime();
            bytesWrittenThisRun = 0L;
            sessionSegIndex = 0;
            sessionStamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
            queue.clear();

            writerThread = new Thread(new WriterLoop(), "rdx-diag-writer");
            writerThread.setDaemon(true);
            writerThread.start();

            startReaders();
            enqueueDirect("SESSION_START", "reason=" + reason + " limitMb=" + limitMb
                + " recoveredCrashSegs=" + recovered + " appVer=" + appVersionName(appCtx));
            Log.i(TAG, "DIAG_REC_STARTED reason=" + reason + " limitMb=" + limitMb + " recovered=" + recovered);
        }
    }

    private static void startReaders() {
            logcatThread = new Thread(new LogcatTailLoop(), "rdx-diag-logcat");
            logcatThread.setDaemon(true);
            logcatThread.start();

            heartbeatThread = new Thread(new HeartbeatLoop(), "rdx-diag-hb");
            heartbeatThread.setDaemon(true);
            heartbeatThread.start();
    }

    static void stop(String reason) {
        Thread wt, lt, ht;
        java.lang.Process lp;
        synchronized (LOCK) {
            if (!running) return;
            enqueueDirect("SESSION_END", "reason=" + reason + " writtenBytes=" + bytesWrittenThisRun
                + " dropped=" + droppedLines.get());
            flushNow = true;
            running = false;
            wt = writerThread; lt = logcatThread; ht = heartbeatThread;
            lp = logcatProc;
            writerThread = null; logcatThread = null; heartbeatThread = null; logcatProc = null;
        }
        if (lp != null) { try { lp.destroy(); } catch (Throwable ignored) { } }
        if (lt != null) lt.interrupt();
        if (ht != null) ht.interrupt();
        if (wt != null) {
            try { wt.join(1500L); } catch (InterruptedException ignored) { }
        }
        Log.i(TAG, "DIAG_REC_STOPPED reason=" + reason);
    }

    /** Lightweight non-blocking event log (zero work when recording is OFF). */
    static void noteEvent(String category, String detail) {
        if (!running) return;
        enqueueDirect(category, detail);
    }

    /**
     * Marks a detected incident (video freeze, audio underrun, audio focus/ducking anomaly,
     * Wi-Fi stall, AA reconnect, USB drop, IDS transition, CPU/RAM pressure) with pre/post context.
     */
    static void markIncident(String type, String summary) {
        if (!running) return;
        CommunityVehicle.event(type);
        if (metricsOnly) return;
        String cleanType = (type == null || type.trim().isEmpty()) ? "INCIDENT" : type.trim().toUpperCase(Locale.US);
        String cleanSum = DiagRecorderLogic.sanitizeLine(summary == null ? "" : summary);
        if (cleanSum == null) cleanSum = "(sanitized)";

        long nowWall = System.currentTimeMillis();
        long nowMono = SystemClock.elapsedRealtime();
        postIncidentUntilMs = nowMono + POST_INCIDENT_WINDOW_MS;
        String id = "inc-" + sessionStamp + "-" + incidentSeq.incrementAndGet();
        String seg = activeFileName;
        if (seg.endsWith(DiagRecorderLogic.ACTIVE_SUFFIX)) {
            seg = seg.substring(0, seg.length() - DiagRecorderLogic.ACTIVE_SUFFIX.length());
        }

        enqueueDirect("INCIDENT_START", "id=" + id + " type=" + cleanType + " " + cleanSum);
        synchronized (preRing) {
            for (String prev : preRing) {
                offerLine("  [PRE] " + prev);
            }
        }
        flushNow = true;

        // Append structured incident index entry asynchronously via writer queue marker
        String tsIso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(new Date(nowWall));
        String json = "{\"id\":" + DiagRecorderLogic.jsonStr(id)
            + ",\"ts\":" + DiagRecorderLogic.jsonStr(tsIso)
            + ",\"monoMs\":" + nowMono
            + ",\"type\":" + DiagRecorderLogic.jsonStr(cleanType)
            + ",\"summary\":" + DiagRecorderLogic.jsonStr(cleanSum)
            + ",\"segment\":" + DiagRecorderLogic.jsonStr(seg) + "}";
        offerLine("\u0001INC_IDX:" + json);
    }

    /** Compact live status line for Acura Developer & Diagnostics settings UI. */
    static String uiSummary(Context c) {
        boolean enabled = AppSettings.feature(c, AppSettings.CONTINUOUS_DIAG_REC);
        int limitMb = AppSettings.diagStorageLimitMb(c);
        File dir = storageDir(c);
        long used = DiagRecorderLogic.computeTotalUsageBytes(dir);
        long limitBytes = (long) limitMb * 1024L * 1024L;
        long remMin = DiagRecorderLogic.estimateRemainingMinutes(used, limitBytes, observedBytesPerMin());
        int incCount = DiagRecorderLogic.readRecentIncidents(dir, 200).size();
        if (running && metricsOnly) return "REC ON · Community metrics only";
        String prefix = (enabled && running) ? "REC ON" : (enabled ? "ARMED" : "OFF");
        return prefix + " \u00B7 " + DiagRecorderLogic.formatMb(used) + " / " + limitMb + " MB"
            + " \u00B7 " + DiagRecorderLogic.formatDurationMinutes(remMin)
            + (incCount > 0 ? (" \u00B7 " + incCount + " inc") : "");
    }

    static String statusJson(Context c) {
        boolean enabled = AppSettings.feature(c, AppSettings.CONTINUOUS_DIAG_REC);
        int limitMb = AppSettings.diagStorageLimitMb(c);
        File dir = storageDir(c);
        return DiagRecorderLogic.buildStatusJson(
            dir, enabled || CommunityVehicle.active(), limitMb, running, observedBytesPerMin(), droppedLines.get(), appVersionName(c));
    }

    static int clearStoredLogs(Context c) {
        File dir = storageDir(c);
        int deleted = DiagRecorderLogic.clearAll(dir, running ? activeFileName : null);
        // Also clear incidents index when user explicitly clears logs
        if (dir != null) {
            File inc = new File(dir, DiagRecorderLogic.INCIDENTS_FILE);
            if (inc.exists()) inc.delete();
        }
        Log.i(TAG, "DIAG_REC_CLEARED files=" + deleted);
        return deleted;
    }

    static DiagRecorderLogic.ExportResult buildExport(Context c, String scope, String target, File outZip) {
        flushNow = true;
        File dir = storageDir(c);
        String header = "Vehicle: " + android.os.Build.BRAND + " " + android.os.Build.MODEL
            + " (" + android.os.Build.DEVICE + " Android " + android.os.Build.VERSION.RELEASE + ")\n"
            + "Hackura: " + appVersionName(c) + "\n"
            + "Settings: " + AppSettings.snapshot(c).describe() + "\n"
            + "Recording enabled=" + AppSettings.feature(c, AppSettings.CONTINUOUS_DIAG_REC)
            + " limitMb=" + AppSettings.diagStorageLimitMb(c)
            + " droppedLines=" + droppedLines.get();
        return DiagRecorderLogic.buildExportZip(dir, scope, target, header, outZip);
    }

    private static double observedBytesPerMin() {
        if (!running || startedAtMs <= 0L) return DiagRecorderLogic.DEFAULT_BYTES_PER_MIN;
        long elapsedMs = SystemClock.elapsedRealtime() - startedAtMs;
        if (elapsedMs < 30000L || bytesWrittenThisRun < 4096L) return DiagRecorderLogic.DEFAULT_BYTES_PER_MIN;
        return (bytesWrittenThisRun * 60000.0) / elapsedMs;
    }

    private static void enqueueDirect(String cat, String msg) {
        if (metricsOnly) return;
        String clean = DiagRecorderLogic.sanitizeLine(msg);
        if (clean == null) return;
        String ts = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date());
        String postTag = (SystemClock.elapsedRealtime() <= postIncidentUntilMs) ? " [POST]" : "";
        String full = ts + " [" + cat + "]" + postTag + " " + clean;
        synchronized (preRing) {
            preRing.addLast(full);
            while (preRing.size() > PRE_CONTEXT_LINES) preRing.removeFirst();
        }
        offerLine(full);
    }

    private static void offerLine(String line) {
        if (!queue.offer(line)) {
            queue.poll(); // drop oldest line instead of blocking caller thread
            droppedLines.incrementAndGet();
            queue.offer(line);
        }
    }

    static int vehicleVersion(Context c) throws Exception {
        return c.getPackageManager().getPackageInfo(c.getPackageName(),0).versionCode;
    }

    private static String appVersionName(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "unknown";
        }
    }

    private static final class WriterLoop implements Runnable {
        private File activeFile;
        private BufferedOutputStream bos;
        private long segBytes = 0L;
        private String segShare = "";
        private long lastFlushMs = 0L;

        @Override public void run() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_LOWEST);
            try {
                openNextSegment();
                lastFlushMs = SystemClock.elapsedRealtime();
                while (running || !queue.isEmpty()) {
                    String line = queue.poll(500L, TimeUnit.MILLISECONDS);
                    long now = SystemClock.elapsedRealtime();
                    if (line != null) {
                        if (line.startsWith("\u0001INC_IDX:")) {
                            appendIncidentIndex(line.substring(9));
                        } else {
                            writeLine(line);
                        }
                    }
                    if (bos != null && !segShare.equals(CommunityVehicle.shareCode())) openNextSegment();
                    if (flushNow || (now - lastFlushMs >= FLUSH_INTERVAL_MS)) {
                        flushNow = false;
                        flushCurrent();
                        lastFlushMs = now;
                    }
                }
            } catch (InterruptedException ignored) {
            } catch (Throwable t) {
                Log.w(TAG, "DIAG_WRITER_ERR " + t.getClass().getSimpleName());
            } finally {
                finalizeCurrentSegment();
            }
        }

        private void openNextSegment() throws IOException {
            finalizeCurrentSegment();
            sessionSegIndex++;
            segShare = CommunityVehicle.shareCode();
            String base = String.format(Locale.US, "sess-%s-s%03d%s.log", sessionStamp, sessionSegIndex, segShare.isEmpty() ? "" : "-share-" + segShare);
            activeFileName = base + DiagRecorderLogic.ACTIVE_SUFFIX;
            activeFile = new File(storageDir, activeFileName);
            bos = new BufferedOutputStream(new FileOutputStream(activeFile, true), 16384);
            segBytes = activeFile.length();
            int limitMb = (appCtx != null) ? AppSettings.diagStorageLimitMb(appCtx) : DiagRecorderLogic.DEFAULT_STORAGE_MB;
            DiagRecorderLogic.enforceStorageCap(storageDir, (long) limitMb * 1024L * 1024L, activeFileName);
        }

        private void writeLine(String line) throws IOException {
            // Permission to share starts and ends with the file, never in the middle of one.
            if (bos == null || !segShare.equals(CommunityVehicle.shareCode())) openNextSegment();
            byte[] b = (line + "\n").getBytes(StandardCharsets.UTF_8);
            bos.write(b);
            segBytes += b.length;
            bytesWrittenThisRun += b.length;
            if (segBytes >= DiagRecorderLogic.SEGMENT_MAX_BYTES) {
                openNextSegment();
            }
        }

        private void flushCurrent() {
            if (bos != null) {
                try { bos.flush(); } catch (IOException ignored) { }
            }
        }

        private void finalizeCurrentSegment() {
            if (bos != null) {
                try { bos.flush(); } catch (IOException ignored) { }
                try { bos.close(); } catch (IOException ignored) { }
                bos = null;
            }
            if (activeFile != null && activeFile.exists()) {
                String n = activeFile.getName();
                if (n.endsWith(DiagRecorderLogic.ACTIVE_SUFFIX)) {
                    File fin = new File(storageDir, n.substring(0, n.length() - DiagRecorderLogic.ACTIVE_SUFFIX.length()));
                    if (fin.exists()) fin.delete();
                    activeFile.renameTo(fin);
                }
                activeFile = null;
                activeFileName = "";
            }
        }

        private void appendIncidentIndex(String jsonLine) {
            if (storageDir == null) return;
            FileOutputStream fos = null;
            try {
                fos = new FileOutputStream(new File(storageDir, DiagRecorderLogic.INCIDENTS_FILE), true);
                fos.write((jsonLine + "\n").getBytes(StandardCharsets.UTF_8));
                fos.flush();
            } catch (IOException ignored) {
            } finally {
                if (fos != null) try { fos.close(); } catch (IOException ignored) { }
            }
        }
    }

    /** Allowlisted low-overhead logcat tailer — never captures notification/messaging/PII tags. */
    private static final class LogcatTailLoop implements Runnable {
        @Override public void run() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_LOWEST);
            while (running && Thread.currentThread()==logcatThread) {
                java.lang.Process p = null;
                BufferedReader br = null;
                try {
                    p = Runtime.getRuntime().exec(new String[] {
                        "logcat", "-v", "time", "-T", "1",
                        "RDX.AA:I", "RDX.SESSION:I", "RDX.AUDIO:I", "RDX.AAOVERLAY:I", "RDX.MIRROR:I",
                        "RDX.USB:I", "RDX.PERSIST:I", "RDX.WIFI:I", "RDX.OTA:I",
                        "RDX.IDS:I", "RDX.MID:I", "RDX.NAV:I", "RDX.LAUNCHER:I", "RDX.SETTINGS:I",
                        "AndroidRuntime:E", "MediaCodec:W", "AudioFlinger:W", "AudioTrack:W", "*:S"
                    });
                    logcatProc = p;
                    br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8), 8192);
                    String line;
                    while (running && Thread.currentThread()==logcatThread && (line = br.readLine()) != null) {
                        if (Thread.currentThread()!=logcatThread) return;
                        if (metricsOnly) {
                            if (line.contains("FATAL EXCEPTION")) CommunityVehicle.event("CRASH");
                            else if (line.contains("AUDIO_UNDERRUN") || line.contains("underrun")) CommunityVehicle.event("AUDIO_UNDERRUN");
                            continue;
                        }
                        String clean = DiagRecorderLogic.sanitizeLine(line);
                        if (clean == null) continue;
                        synchronized (preRing) {
                            preRing.addLast(clean);
                            while (preRing.size() > PRE_CONTEXT_LINES) preRing.removeFirst();
                        }
                        offerLine(clean);
                        if (clean.contains("FATAL EXCEPTION")) {
                            markIncident("CRASH", clean);
                        } else if (clean.contains("AUDIO_UNDERRUN") || clean.contains("underrun")) {
                            markIncident("AUDIO_UNDERRUN", clean);
                        }
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (br != null) try { br.close(); } catch (IOException ignored) { }
                    if (p != null) try { p.destroy(); } catch (Throwable ignored) { }
                    if (logcatProc == p) logcatProc = null;
                }
                if (running) {
                    try { Thread.sleep(3000L); } catch (InterruptedException e) { return; }
                }
            }
        }
    }

    /** Lightweight 10-second /proc CPU, RAM, and Wi-Fi/TCP counter heartbeat. */
    private static final class HeartbeatLoop implements Runnable {
        private long prevCpuTotal = -1L, prevCpuIdle = -1L;
        private final CpuTop procs = new CpuTop("/proc", "/proc/stat");
        private final CpuTop threads = new CpuTop("/proc/self/task", "/proc/stat");
        private int beats;
        private long prevRetrans = -1L;
        private long prevRxDrop = -1L, prevTxDrop = -1L;

        @Override public void run() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_LOWEST);
            while (running) {
                try {
                    Thread.sleep(HEARTBEAT_INTERVAL_MS);
                    if (Thread.currentThread()!=heartbeatThread) return;
                    CommunityVehicle.expire(appCtx);
                    if (!running) break;
                    int cpuPct = sampleCpuPercent();
                    long[] mem = sampleMemMb();
                    long[] net = sampleWifiDropsAndRetrans();
                    Runtime rt = Runtime.getRuntime();
                    long heapMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L);
                    CommunityStats stats=CommunityVehicle.current();
                    if (stats!=null) {
                        stats.sample(cpuPct,mem[0],mem[1],heapMb,net[0],net[1]);
                        stats.detail(cpuPct,ownPct,AaSessionService.sessionActiveNow(),AaSessionService.tcpSessionNow(),
                            AaOverlayService.phoneVideoNow(),AaOverlayService.splitNow(),HondaNavProviderService.miniMapNow(),AppSettings.videoFps(appCtx));
                    }
                    String line = "cpu=" + cpuPct + "% hackura=" + ownPct + "% memAvail=" + mem[0] + "/" + mem[1] + "MB heap=" + heapMb
                        + "MB wifiDrops+=" + net[0] + " tcpRetrans+=" + net[1];
                    enqueueDirect("SYS_HB", line);
                    if (!metricsOnly && ++beats % 6 == 0) { // about once a minute, and only when logs are being saved
                        enqueueDirect("CPU_TOP", procs.sample(8));
                        enqueueDirect("CPU_OWN", threads.sample(6));
                    }
                    if (cpuPct >= 92 || (mem[1] > 0 && mem[0] > 0 && mem[0] < 90)) {
                        markIncident("CPU_RAM_PRESSURE", line);
                    }
                } catch (InterruptedException e) {
                    return;
                } catch (Throwable ignored) { }
            }
        }

        private int ownPct = -1;
        private long prevOwn = -1L;

        /** User plus system ticks of this process: fields 14 and 15 of /proc/self/stat. */
        private long ownCpuTicks() {
            String line = readFirstLine("/proc/self/stat");
            int end = line == null ? -1 : line.lastIndexOf(')');
            if (end < 0) return -1L;
            String[] f = line.substring(end + 1).trim().split("\\s+");
            try { return Long.parseLong(f[11]) + Long.parseLong(f[12]); } catch (RuntimeException e) { return -1L; }
        }

        private int sampleCpuPercent() {
            String first = readFirstLine("/proc/stat");
            if (first == null || !first.startsWith("cpu ")) return -1;
            String[] parts = first.trim().split("\\s+");
            if (parts.length < 5) return -1;
            long total = 0L;
            for (int i = 1; i < parts.length; i++) {
                try { total += Long.parseLong(parts[i]); } catch (NumberFormatException ignored) { }
            }
            long idle = 0L;
            try {
                idle = Long.parseLong(parts[4]) + (parts.length > 5 ? Long.parseLong(parts[5]) : 0L);
            } catch (NumberFormatException ignored) { }
            int pct = -1;
            if (prevCpuTotal >= 0L && total > prevCpuTotal) {
                long dt = total - prevCpuTotal;
                long di = Math.max(0L, idle - prevCpuIdle);
                pct = (int) Math.max(0L, Math.min(100L, ((dt - di) * 100L) / dt));
            }
            // Hackura's own share of the same period, on the same 0-100 scale, to tell our load from the rest of the car.
            long own = ownCpuTicks();
            ownPct = prevOwn >= 0L && own >= prevOwn && prevCpuTotal >= 0L && total > prevCpuTotal
                ? (int) Math.min(100L, (own - prevOwn) * 100L / (total - prevCpuTotal)) : -1;
            prevOwn = own;
            prevCpuTotal = total;
            prevCpuIdle = idle;
            return pct;
        }

        private long[] sampleMemMb() {
            long totalKb = 0L, availKb = 0L, freeKb = 0L, cachedKb = 0L;
            BufferedReader br = null;
            try {
                br = new BufferedReader(new FileReader("/proc/meminfo"));
                String l;
                int lines = 0;
                while ((l = br.readLine()) != null && lines++ < 12) {
                    if (l.startsWith("MemTotal:")) totalKb = parseKb(l);
                    else if (l.startsWith("MemAvailable:")) availKb = parseKb(l);
                    else if (l.startsWith("MemFree:")) freeKb = parseKb(l);
                    else if (l.startsWith("Cached:")) cachedKb = parseKb(l);
                }
            } catch (IOException ignored) {
            } finally {
                if (br != null) try { br.close(); } catch (IOException ignored) { }
            }
            if (availKb <= 0L) availKb = freeKb + cachedKb;
            return new long[] { availKb / 1024L, totalKb / 1024L };
        }

        private long[] sampleWifiDropsAndRetrans() {
            long rxDrop = 0L, txDrop = 0L;
            BufferedReader br = null;
            try {
                br = new BufferedReader(new FileReader("/proc/net/dev"));
                String l;
                while ((l = br.readLine()) != null) {
                    String t = l.trim();
                    if (t.startsWith("wlan") || t.startsWith("p2p")) {
                        int col = t.indexOf(':');
                        if (col > 0) {
                            String[] f = t.substring(col + 1).trim().split("\\s+");
                            if (f.length >= 12) {
                                rxDrop += Long.parseLong(f[3]);
                                txDrop += Long.parseLong(f[11]);
                            }
                        }
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (br != null) try { br.close(); } catch (IOException ignored) { }
            }
            long retrans = 0L;
            BufferedReader snmp = null;
            try {
                snmp = new BufferedReader(new FileReader("/proc/net/snmp"));
                String hdr = null, l;
                while ((l = snmp.readLine()) != null) {
                    if (l.startsWith("Tcp:")) {
                        if (hdr == null) hdr = l;
                        else {
                            String[] hk = hdr.split("\\s+");
                            String[] hv = l.split("\\s+");
                            for (int i = 0; i < Math.min(hk.length, hv.length); i++) {
                                if ("RetransSegs".equals(hk[i])) {
                                    retrans = Long.parseLong(hv[i]);
                                    break;
                                }
                            }
                            break;
                        }
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (snmp != null) try { snmp.close(); } catch (IOException ignored) { }
            }
            long dDrop = (prevRxDrop >= 0L) ? Math.max(0L, (rxDrop - prevRxDrop) + (txDrop - prevTxDrop)) : 0L;
            long dRetr = (prevRetrans >= 0L) ? Math.max(0L, retrans - prevRetrans) : 0L;
            prevRxDrop = rxDrop;
            prevTxDrop = txDrop;
            prevRetrans = retrans;
            return new long[] { dDrop, dRetr };
        }

        private long parseKb(String line) {
            String[] p = line.trim().split("\\s+");
            if (p.length >= 2) {
                try { return Long.parseLong(p[1]); } catch (NumberFormatException ignored) { }
            }
            return 0L;
        }

        private String readFirstLine(String path) {
            BufferedReader br = null;
            try {
                br = new BufferedReader(new FileReader(path));
                return br.readLine();
            } catch (IOException ignored) {
                return null;
            } finally {
                if (br != null) try { br.close(); } catch (IOException ignored) { }
            }
        }
    }
}
