package com.ysk.hackuracast;

import android.content.Context;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Phone-side receiver, SHA-256 verifier, and session/incident state store for
 * Hackura Vehicle Continuous Diagnostic Recording over authenticated Wi-Fi (TCP 5299).
 */
final class VehicleDiagClient {

    static final class SessionEntry {
        final String name;
        final long bytes;
        final boolean active;
        SessionEntry(String name, long bytes, boolean active) {
            this.name = name; this.bytes = bytes; this.active = active;
        }
    }

    static final class IncidentEntry {
        final String id;
        final String ts;
        final String type;
        final String summary;
        final String segment;
        IncidentEntry(String id, String ts, String type, String summary, String segment) {
            this.id = id; this.ts = ts; this.type = type; this.summary = summary; this.segment = segment;
        }
    }

    static volatile boolean statusKnown = false;
    static volatile boolean enabled = false;
    static volatile boolean recording = false;
    static volatile int limitMb = 32;
    static volatile long usedBytes = 0L;
    static volatile String remainingText = "";
    static volatile String statusMessage = "Connect Standby to load vehicle diagnostics.";
    static volatile boolean busy = false;
    static volatile File lastExportZip = null;
    static volatile List<SessionEntry> sessions = new ArrayList<SessionEntry>();
    static volatile List<IncidentEntry> incidents = new ArrayList<IncidentEntry>();

    /** Same limit the vehicle applies when it builds the export. */
    static final long MAX_ZIP_BYTES = 16L * 1024L * 1024L;

    static boolean validOffer(long bytes, String sha) {
        return bytes > 0L && bytes <= MAX_ZIP_BYTES && sha != null && sha.matches("[0-9a-f]{64}");
    }

    private static final Object RX_LOCK = new Object();
    private static File partFile;
    private static String targetFileName = "";
    private static long expectedBytes = 0L;
    private static long receivedBytes = 0L;
    private static String expectedSha = "";
    private static BufferedOutputStream outStream;
    private static MessageDigest digest;

    private VehicleDiagClient() { }

    static String formatSummaryLine() {
        if (!statusKnown) return statusMessage;
        String state = (enabled && recording) ? "Recording ON" : (enabled ? "Armed" : "Recording OFF");
        double usedMb = usedBytes / (1024.0 * 1024.0);
        return String.format(Locale.US, "%s \u00B7 %.1f / %d MB (%s) \u00B7 %d sessions \u00B7 %d incidents",
            state, usedMb, limitMb, remainingText.isEmpty() ? "--" : remainingText,
            sessions.size(), incidents.size());
    }

    static void onDisconnected() {
        synchronized (RX_LOCK) {
            abortTransferLocked();
        }
        if (busy) {
            busy = false;
            statusMessage = "Vehicle Wi-Fi disconnected during diagnostic transfer.";
        }
    }

    static void onMeta(Context ctx, String json) {
        if (json == null || json.isEmpty()) return;
        try {
            JSONObject obj = new JSONObject(json);
            String op = obj.optString("op", "");
            if ("status".equals(op)) {
                applyStatusObject(obj);
                busy = false;
                statusMessage = formatSummaryLine();
            } else if ("cleared".equals(op)) {
                int del = obj.optInt("deleted", 0);
                JSONObject st = obj.optJSONObject("status");
                if (st != null) applyStatusObject(st);
                busy = false;
                statusMessage = "Cleared " + del + " stored vehicle log file(s).";
            } else if ("download_start".equals(op)) {
                synchronized (RX_LOCK) {
                    abortTransferLocked();
                    long offeredBytes = obj.optLong("totalBytes", 0L);
                    String offeredSha = obj.optString("sha256", "").toLowerCase(Locale.US);
                    if (!validOffer(offeredBytes, offeredSha)) {
                        busy = false;
                        statusMessage = "Vehicle sent an export without a valid size or checksum. Nothing was saved.";
                        return;
                    }
                    File dir = DiagExportProvider.exportsDir(ctx);
                    if (dir == null) {
                        busy = false;
                        statusMessage = "Phone export storage unavailable.";
                        return;
                    }
                    String fn = obj.optString("fileName", "hackura-diag.zip").replaceAll("[^a-zA-Z0-9._-]", "");
                    if (!fn.endsWith(".zip")) fn += ".zip";
                    targetFileName = fn;
                    expectedBytes = offeredBytes;
                    expectedSha = offeredSha;
                    receivedBytes = 0L;
                    partFile = new File(dir, fn + ".part");
                    if (partFile.exists()) partFile.delete();
                    outStream = new BufferedOutputStream(new FileOutputStream(partFile), 32768);
                    digest = MessageDigest.getInstance("SHA-256");
                    busy = true;
                    statusMessage = "Downloading diagnostics (0%)...";
                }
            } else if ("download_done".equals(op)) {
                synchronized (RX_LOCK) {
                    finishTransferLocked(ctx);
                }
            } else if ("download_err".equals(op)) {
                synchronized (RX_LOCK) {
                    abortTransferLocked();
                }
                busy = false;
                statusMessage = "Vehicle diagnostic error: " + obj.optString("error", "unknown");
            }
        } catch (Exception e) {
            synchronized (RX_LOCK) { abortTransferLocked(); }
            busy = false;
            statusMessage = "Diagnostic parse error: " + e.getClass().getSimpleName();
        }
    }

    static void onChunk(byte[] data) {
        if (data == null || data.length == 0) return;
        synchronized (RX_LOCK) {
            if (outStream == null || digest == null) return;
            if (data.length > expectedBytes - receivedBytes) {
                abortTransferLocked();
                busy = false;
                statusMessage = "Diagnostic ZIP is larger than announced. Nothing was saved.";
                return;
            }
            try {
                outStream.write(data);
                digest.update(data);
                receivedBytes += data.length;
                int pct = (int) Math.min(99L, (receivedBytes * 100L) / expectedBytes);
                statusMessage = "Downloading diagnostics (" + pct + "%)...";
            } catch (IOException e) {
                abortTransferLocked();
                busy = false;
                statusMessage = "Failed writing diagnostic ZIP on phone.";
            }
        }
    }

    private static void finishTransferLocked(Context ctx) {
        if (outStream == null || partFile == null || digest == null) {
            busy = false;
            return;
        }
        try {
            outStream.flush();
            outStream.close();
            outStream = null;
            byte[] d = digest.digest();
            digest = null;
            StringBuilder hex = new StringBuilder(64);
            for (int i = 0; i < d.length; i++) hex.append(String.format(Locale.US, "%02x", d[i] & 0xFF));
            String actualSha = hex.toString();
            if (receivedBytes != expectedBytes || !expectedSha.equals(actualSha)) {
                partFile.delete();
                partFile = null;
                busy = false;
                statusMessage = "Diagnostic ZIP checksum mismatch. Retry transfer.";
                return;
            }
            File dir = DiagExportProvider.exportsDir(ctx);
            File finalFile = new File(dir, targetFileName);
            if (finalFile.exists()) finalFile.delete();
            if (!partFile.renameTo(finalFile)) {
                partFile.delete();
                partFile = null;
                busy = false;
                statusMessage = "Failed saving diagnostic ZIP.";
                return;
            }
            partFile = null;
            lastExportZip = finalFile;
            busy = false;
            statusMessage = String.format(Locale.US, "Exported %s (%d KB, SHA-256 verified)",
                finalFile.getName(), Math.max(1L, finalFile.length() / 1024L));
        } catch (Exception e) {
            abortTransferLocked();
            busy = false;
            statusMessage = "Failed finalizing diagnostic ZIP.";
        }
    }

    private static void abortTransferLocked() {
        if (outStream != null) {
            try { outStream.close(); } catch (IOException ignored) { }
            outStream = null;
        }
        digest = null;
        if (partFile != null) {
            partFile.delete();
            partFile = null;
        }
        expectedBytes = 0L;
        receivedBytes = 0L;
        expectedSha = "";
    }

    private static void applyStatusObject(JSONObject obj) {
        statusKnown = true;
        enabled = obj.optBoolean("enabled", false);
        recording = obj.optBoolean("recording", false);
        limitMb = obj.optInt("limitMb", 32);
        usedBytes = obj.optLong("usedBytes", 0L);
        remainingText = obj.optString("remainingText", "");

        List<SessionEntry> sList = new ArrayList<SessionEntry>();
        JSONArray sArr = obj.optJSONArray("sessions");
        if (sArr != null) {
            for (int i = 0; i < sArr.length(); i++) {
                JSONObject s = sArr.optJSONObject(i);
                if (s != null) {
                    sList.add(new SessionEntry(
                        s.optString("name", ""),
                        s.optLong("bytes", 0L),
                        s.optBoolean("active", false)
                    ));
                }
            }
        }
        sessions = sList;

        List<IncidentEntry> iList = new ArrayList<IncidentEntry>();
        JSONArray iArr = obj.optJSONArray("incidents");
        if (iArr != null) {
            for (int i = 0; i < iArr.length(); i++) {
                JSONObject inc = iArr.optJSONObject(i);
                if (inc != null) {
                    iList.add(new IncidentEntry(
                        inc.optString("id", ""),
                        inc.optString("ts", ""),
                        inc.optString("type", "INCIDENT"),
                        inc.optString("summary", ""),
                        inc.optString("segment", "")
                    ));
                }
            }
        }
        incidents = iList;
    }
}
