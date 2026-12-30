package com.rdx.fullscreen.usbhelper;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Pure-Java core engine for Hackura Continuous Diagnostic Recording.
 *
 * Host-testable with zero Android framework dependencies:
 * - Rotating 1 MB session segments with configurable 16 / 32 / 64 MB storage cap.
 * - Crash-safe recovery of unexpected shutdown ".active" segments without corrupting history.
 * - Strict privacy sanitizer blocking notification/message content, credentials, and PII.
 * - Incident index management + compressed sanitized ZIP export with SHA-256 verification.
 */
final class DiagRecorderLogic {

    static final int[] STORAGE_MB_CHOICES = {16, 32, 64};
    static final int DEFAULT_STORAGE_MB = 32;
    static final long SEGMENT_MAX_BYTES = 1024L * 1024L; // 1 MB per segment
    static final long MAX_EXPORT_ZIP_BYTES = 16L * 1024L * 1024L;
    static final String INCIDENTS_FILE = "incidents.jsonl";
    static final String ACTIVE_SUFFIX = ".active";
    static final double DEFAULT_BYTES_PER_MIN = 48.0 * 1024.0; // conservative ~48 KB/min estimate

    private static final Pattern BLOCKED_CONTENT = Pattern.compile(
        "(?i)(NotificationManager|NotificationListener|NotificationRecord|SmsMessage|MmsService|MessagingService"
        + "|CallLog|ContactsProvider|AccountManager|AuthToken|Set-Cookie|Cookie:|Authorization:|"
        + "android\\.text=|android\\.bigText=|android\\.subText=|android\\.title=|messageBody=|smsBody=)");

    private static final Pattern KV_SECRET = Pattern.compile(
        "(?i)\\b(password|passwd|pwd|token|access_token|refresh_token|id_token|secret|api_key|apikey"
        + "|cookie|psk|passphrase|phoneSerial|serialNumber|serial|iccid|imei|imsi|meid|subscriberId"
        + "|phoneNumber|msisdn|ssid|bssid|mac)\\s*([=:])\\s*([^\\s,;\"'}\\]]+)");

    private static final Pattern BEARER_PAT = Pattern.compile("(?i)\\bBearer\\s+[A-Za-z0-9._~+/=-]{8,}");
    private static final Pattern EMAIL_PAT = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern MAC_PAT = Pattern.compile("\\b([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}\\b");
    private static final Pattern PHONE_PAT = Pattern.compile("(?<!\\d)(?:\\+?1[-.\\s]?)?\\(?\\d{3}\\)?[-.\\s]\\d{3}[-.\\s]\\d{4}(?!\\d)");
    private static final Pattern LONG_NUM_ID = Pattern.compile("(?<!\\d)\\d{15,22}(?!\\d)");

    static final class ExportResult {
        final boolean ok;
        final String error;
        final int fileCount;
        final long rawBytes;
        final long zipBytes;
        final String sha256;

        ExportResult(boolean ok, String error, int fileCount, long rawBytes, long zipBytes, String sha256) {
            this.ok = ok;
            this.error = error == null ? "" : error;
            this.fileCount = fileCount;
            this.rawBytes = rawBytes;
            this.zipBytes = zipBytes;
            this.sha256 = sha256 == null ? "" : sha256;
        }
    }

    static int validStorageMb(int mb) {
        for (int c : STORAGE_MB_CHOICES) if (c == mb) return c;
        return DEFAULT_STORAGE_MB;
    }

    static int nextStorageMb(int mb) {
        for (int i = 0; i < STORAGE_MB_CHOICES.length; i++) {
            if (STORAGE_MB_CHOICES[i] == mb) return STORAGE_MB_CHOICES[(i + 1) % STORAGE_MB_CHOICES.length];
        }
        return DEFAULT_STORAGE_MB;
    }

    /**
     * Strict privacy filter applied before writing AND on export.
     * Returns null when a line must be dropped completely (notification/message/credential leakage).
     */
    static String sanitizeLine(String raw) {
        if (raw == null) return null;
        String line = raw.replace('\r', ' ').trim();
        if (line.isEmpty()) return null;
        if (BLOCKED_CONTENT.matcher(line).find()) return null;
        line = KV_SECRET.matcher(line).replaceAll("$1$2<REDACTED>");
        line = BEARER_PAT.matcher(line).replaceAll("Bearer <REDACTED>");
        line = EMAIL_PAT.matcher(line).replaceAll("<EMAIL>");
        line = MAC_PAT.matcher(line).replaceAll("<MAC>");
        line = PHONE_PAT.matcher(line).replaceAll("<PHONE>");
        line = LONG_NUM_ID.matcher(line).replaceAll("<ID>");
        if (line.length() > 1024) line = line.substring(0, 1024) + "...";
        return line;
    }

    /**
     * Recovers any ".log.active" segment files left open by an unexpected vehicle power cut.
     * Trims any truncated partial final line so UTF-8/line framing stays intact, appends a
     * recovery marker, and atomically renames to a finalized ".log" file.
     */
    static int recoverCrashSegments(File dir) {
        if (dir == null || !dir.isDirectory()) return 0;
        File[] files = dir.listFiles();
        if (files == null) return 0;
        int recovered = 0;
        for (File f : files) {
            String name = f.getName();
            if (!name.endsWith(".log" + ACTIVE_SUFFIX)) continue;
            String finalName = name.substring(0, name.length() - ACTIVE_SUFFIX.length());
            File dest = new File(dir, finalName);
            try {
                if (f.length() == 0L) {
                    f.delete();
                    continue;
                }
                trimPartialTrailingLine(f);
                FileOutputStream fos = new FileOutputStream(f, true);
                try {
                    fos.write("\n[RECOVERED_AFTER_UNEXPECTED_SHUTDOWN]\n".getBytes(StandardCharsets.UTF_8));
                    fos.getFD().sync();
                } finally {
                    fos.close();
                }
                if (dest.exists()) dest.delete();
                if (f.renameTo(dest)) recovered++;
            } catch (IOException ignored) {
                // Best-effort crash recovery; never throw during boot
            }
        }
        return recovered;
    }

    private static void trimPartialTrailingLine(File f) throws IOException {
        RandomAccessFile raf = new RandomAccessFile(f, "rw");
        try {
            long len = raf.length();
            if (len <= 0L) return;
            raf.seek(len - 1L);
            if (raf.readByte() == '\n') return;
            long scan = Math.min(len, 4096L);
            long start = len - scan;
            byte[] tail = new byte[(int) scan];
            raf.seek(start);
            raf.readFully(tail);
            int lastNl = -1;
            for (int i = tail.length - 1; i >= 0; i--) {
                if (tail[i] == '\n') { lastNl = i; break; }
            }
            if (lastNl >= 0) {
                raf.setLength(start + lastNl + 1L);
            }
        } finally {
            raf.close();
        }
    }

    static List<File> listLogSegmentsSortedOldestFirst(File dir) {
        List<File> out = new ArrayList<File>();
        if (dir == null || !dir.isDirectory()) return out;
        File[] files = dir.listFiles();
        if (files == null) return out;
        for (File f : files) {
            if (!f.isFile()) continue;
            String n = f.getName();
            if (n.startsWith("sess-") && (n.endsWith(".log") || n.endsWith(".log" + ACTIVE_SUFFIX))) {
                out.add(f);
            }
        }
        Collections.sort(out, new Comparator<File>() {
            @Override public int compare(File a, File b) {
                int c = a.getName().compareTo(b.getName());
                if (c != 0) return c;
                return Long.compare(a.lastModified(), b.lastModified());
            }
        });
        return out;
    }

    static long computeTotalUsageBytes(File dir) {
        if (dir == null || !dir.isDirectory()) return 0L;
        long total = 0L;
        File[] files = dir.listFiles();
        if (files == null) return 0L;
        for (File f : files) {
            if (f.isFile()) total += f.length();
        }
        return total;
    }

    /**
     * Enforces the configured storage cap by deleting the oldest finalized ".log" segments first
     * (never deleting activeFileName) and pruning stale incident index entries.
     */
    static int enforceStorageCap(File dir, long maxBytes, String activeFileName) {
        if (dir == null || !dir.isDirectory() || maxBytes <= 0L) return 0;
        long total = computeTotalUsageBytes(dir);
        if (total <= maxBytes) return 0;
        List<File> segs = listLogSegmentsSortedOldestFirst(dir);
        int deleted = 0;
        for (File f : segs) {
            if (total <= maxBytes) break;
            String n = f.getName();
            if (activeFileName != null && activeFileName.equals(n)) continue;
            if (n.endsWith(ACTIVE_SUFFIX)) continue;
            long sz = f.length();
            if (f.delete()) {
                total -= sz;
                deleted++;
            }
        }
        if (deleted > 0) {
            pruneIncidentsIndex(dir);
        }
        return deleted;
    }

    /** Removes incident entries whose referenced segment has been rotated out. */
    static void pruneIncidentsIndex(File dir) {
        File idx = new File(dir, INCIDENTS_FILE);
        if (!idx.isFile()) return;
        Set<String> present = new HashSet<String>();
        for (File f : listLogSegmentsSortedOldestFirst(dir)) {
            String n = f.getName();
            if (n.endsWith(ACTIVE_SUFFIX)) n = n.substring(0, n.length() - ACTIVE_SUFFIX.length());
            present.add(n);
        }
        List<String> kept = new ArrayList<String>();
        BufferedReader br = null;
        try {
            br = new BufferedReader(new FileReader(idx));
            String line;
            while ((line = br.readLine()) != null) {
                String t = line.trim();
                if (t.isEmpty()) continue;
                String seg = extractJsonField(t, "segment");
                if (seg.isEmpty() || present.contains(seg)) {
                    kept.add(t);
                }
            }
        } catch (IOException ignored) {
            return;
        } finally {
            if (br != null) try { br.close(); } catch (IOException ignored) { }
        }
        // Keep at most last 200 incidents
        if (kept.size() > 200) {
            kept = kept.subList(kept.size() - 200, kept.size());
        }
        File tmp = new File(dir, INCIDENTS_FILE + ".tmp");
        FileOutputStream fos = null;
        try {
            fos = new FileOutputStream(tmp);
            for (String k : kept) {
                fos.write((k + "\n").getBytes(StandardCharsets.UTF_8));
            }
            fos.getFD().sync();
            fos.close();
            fos = null;
            if (idx.exists()) idx.delete();
            tmp.renameTo(idx);
        } catch (IOException ignored) {
            tmp.delete();
        } finally {
            if (fos != null) try { fos.close(); } catch (IOException ignored) { }
        }
    }

    static long estimateRemainingMinutes(long usedBytes, long limitBytes, double observedBytesPerMin) {
        long free = Math.max(0L, limitBytes - usedBytes);
        double rate = observedBytesPerMin >= 4096.0 ? observedBytesPerMin : DEFAULT_BYTES_PER_MIN;
        return Math.max(0L, Math.round(free / rate));
    }

    static String formatDurationMinutes(long mins) {
        if (mins <= 0L) return "Rotating";
        if (mins < 60L) return "~" + mins + "m";
        long h = mins / 60L;
        long m = mins % 60L;
        return m == 0L ? ("~" + h + "h") : ("~" + h + "h " + m + "m");
    }

    static String formatMb(long bytes) {
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    /** Builds a clean JSON status payload listing recording state, sessions, and incidents. */
    static String buildStatusJson(File dir, boolean enabled, int limitMb, boolean recordingActive,
                                  double observedBytesPerMin, long droppedLines, String vehicleVersion) {
        long limitBytes = (long) validStorageMb(limitMb) * 1024L * 1024L;
        long usedBytes = computeTotalUsageBytes(dir);
        long remMin = estimateRemainingMinutes(usedBytes, limitBytes, observedBytesPerMin);
        List<File> segs = listLogSegmentsSortedOldestFirst(dir);
        List<String> incidents = readRecentIncidents(dir, 50);

        StringBuilder sb = new StringBuilder();
        sb.append("{");
        sb.append("\"op\":\"status\",");
        sb.append("\"enabled\":").append(enabled).append(",");
        sb.append("\"recording\":").append(recordingActive).append(",");
        sb.append("\"limitMb\":").append(validStorageMb(limitMb)).append(",");
        sb.append("\"usedBytes\":").append(usedBytes).append(",");
        sb.append("\"remainingMinutes\":").append(remMin).append(",");
        sb.append("\"remainingText\":").append(jsonStr(formatDurationMinutes(remMin))).append(",");
        sb.append("\"droppedLines\":").append(droppedLines).append(",");
        sb.append("\"vehicleVersion\":").append(jsonStr(vehicleVersion)).append(",");

        // Sessions newest first (cap at 40 entries in metadata payload)
        sb.append("\"sessions\":[");
        int sCount = 0;
        for (int i = segs.size() - 1; i >= 0 && sCount < 40; i--) {
            File f = segs.get(i);
            if (sCount > 0) sb.append(",");
            String n = f.getName();
            boolean isAct = n.endsWith(ACTIVE_SUFFIX);
            String cleanName = isAct ? n.substring(0, n.length() - ACTIVE_SUFFIX.length()) : n;
            sb.append("{\"name\":").append(jsonStr(cleanName))
              .append(",\"bytes\":").append(f.length())
              .append(",\"mtime\":").append(f.lastModified())
              .append(",\"active\":").append(isAct).append("}");
            sCount++;
        }
        sb.append("],");

        // Incidents newest first
        sb.append("\"incidents\":[");
        int iCount = 0;
        for (int i = incidents.size() - 1; i >= 0 && iCount < 40; i--) {
            if (iCount > 0) sb.append(",");
            sb.append(incidents.get(i));
            iCount++;
        }
        sb.append("]}");
        return sb.toString();
    }

    static List<String> readRecentIncidents(File dir, int maxCount) {
        List<String> list = new ArrayList<String>();
        if (dir == null) return list;
        File idx = new File(dir, INCIDENTS_FILE);
        if (!idx.isFile()) return list;
        BufferedReader br = null;
        try {
            br = new BufferedReader(new FileReader(idx));
            String line;
            while ((line = br.readLine()) != null) {
                String t = line.trim();
                if (t.startsWith("{") && t.endsWith("}")) list.add(t);
            }
        } catch (IOException ignored) {
        } finally {
            if (br != null) try { br.close(); } catch (IOException ignored) { }
        }
        if (list.size() > maxCount) {
            return new ArrayList<String>(list.subList(list.size() - maxCount, list.size()));
        }
        return list;
    }

    /**
     * Packages selected sanitized diagnostic logs into a compressed ZIP archive and computes SHA-256.
     * Supports scope: "latest", "all", "session" (target = segment name), or "incident" (target = incident id).
     */
    static ExportResult buildExportZip(File dir, String scope, String target, String headerSummary, File outZip) {
        if (dir == null || !dir.isDirectory()) {
            return new ExportResult(false, "No diagnostic recordings directory on vehicle.", 0, 0L, 0L, "");
        }
        List<File> allSegs = listLogSegmentsSortedOldestFirst(dir);
        if (allSegs.isEmpty()) {
            return new ExportResult(false, "No recorded sessions available yet.", 0, 0L, 0L, "");
        }

        List<File> selected = selectSegmentsForScope(dir, allSegs, scope, target);
        if (selected.isEmpty()) {
            return new ExportResult(false, "Requested session or incident was rotated out or not found.", 0, 0L, 0L, "");
        }

        ZipOutputStream zos = null;
        long rawBytes = 0L;
        int fileCount = 0;
        try {
            File parent = outZip.getParentFile();
            if (parent != null && !parent.isDirectory()) parent.mkdirs();
            if (outZip.exists()) outZip.delete();

            zos = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(outZip), 16384));
            zos.setLevel(6);

            // 1) Sanitized manifest summary
            StringBuilder manifest = new StringBuilder();
            manifest.append("=== Hackura Continuous Diagnostic Export (Sanitized) ===\n");
            manifest.append("Scope: ").append(scope == null ? "latest" : scope);
            if (target != null && !target.isEmpty()) manifest.append(" (target=").append(target).append(")");
            manifest.append("\n");
            if (headerSummary != null && !headerSummary.isEmpty()) {
                manifest.append(headerSummary).append("\n");
            }
            manifest.append("Included segments: ").append(selected.size()).append("\n");
            for (File f : selected) {
                manifest.append("  - ").append(f.getName()).append(" (").append(f.length()).append(" B)\n");
            }
            byte[] manBytes = manifest.toString().getBytes(StandardCharsets.UTF_8);
            zos.putNextEntry(new ZipEntry("manifest.txt"));
            zos.write(manBytes);
            zos.closeEntry();
            rawBytes += manBytes.length;

            // 2) Incidents index (if present)
            File incFile = new File(dir, INCIDENTS_FILE);
            if (incFile.isFile() && incFile.length() > 0L) {
                zos.putNextEntry(new ZipEntry("incidents.jsonl"));
                rawBytes += writeSanitizedFile(incFile, zos);
                zos.closeEntry();
                fileCount++;
            }

            // 3) Selected log segments (re-sanitized on export as defense-in-depth)
            for (File seg : selected) {
                String entryName = seg.getName();
                if (entryName.endsWith(ACTIVE_SUFFIX)) {
                    entryName = entryName.substring(0, entryName.length() - ACTIVE_SUFFIX.length());
                }
                zos.putNextEntry(new ZipEntry("logs/" + entryName));
                rawBytes += writeSanitizedFile(seg, zos);
                zos.closeEntry();
                fileCount++;
            }

            zos.finish();
            zos.close();
            zos = null;

            long zipLen = outZip.length();
            if (zipLen <= 0L || zipLen > MAX_EXPORT_ZIP_BYTES) {
                outZip.delete();
                return new ExportResult(false, "Export archive invalid or exceeds 16 MB Wi-Fi limit.", 0, rawBytes, zipLen, "");
            }
            String sha = sha256File(outZip);
            return new ExportResult(true, "", fileCount, rawBytes, zipLen, sha);
        } catch (Exception e) {
            if (zos != null) try { zos.close(); } catch (IOException ignored) { }
            if (outZip.exists()) outZip.delete();
            return new ExportResult(false, "Export failed: " + e.getClass().getSimpleName(), 0, rawBytes, 0L, "");
        }
    }

    private static List<File> selectSegmentsForScope(File dir, List<File> allSegs, String scope, String target) {
        String sc = scope == null ? "latest" : scope.toLowerCase(Locale.US).trim();
        List<File> out = new ArrayList<File>();
        if ("all".equals(sc)) {
            out.addAll(allSegs);
            return out;
        }
        if ("session".equals(sc) && target != null && !target.trim().isEmpty()) {
            String want = target.trim();
            for (File f : allSegs) {
                String n = f.getName();
                if (n.equals(want) || n.equals(want + ACTIVE_SUFFIX)) out.add(f);
            }
            return out;
        }
        if ("incident".equals(sc) && target != null && !target.trim().isEmpty()) {
            String wantId = target.trim();
            String segName = "";
            for (String line : readRecentIncidents(dir, 200)) {
                if (wantId.equals(extractJsonField(line, "id"))) {
                    segName = extractJsonField(line, "segment");
                    break;
                }
            }
            if (!segName.isEmpty()) {
                for (int i = 0; i < allSegs.size(); i++) {
                    String n = allSegs.get(i).getName();
                    if (n.equals(segName) || n.equals(segName + ACTIVE_SUFFIX)) {
                        // Include previous + target + next segment for complete pre/post incident context
                        if (i > 0) out.add(allSegs.get(i - 1));
                        out.add(allSegs.get(i));
                        if (i + 1 < allSegs.size()) out.add(allSegs.get(i + 1));
                        return out;
                    }
                }
            }
            return out;
        }
        // Default "latest": include last up to 3 segments (active + recent history)
        int start = Math.max(0, allSegs.size() - 3);
        for (int i = start; i < allSegs.size(); i++) out.add(allSegs.get(i));
        return out;
    }

    private static long writeSanitizedFile(File src, ZipOutputStream zos) throws IOException {
        long written = 0L;
        BufferedReader br = new BufferedReader(new FileReader(src));
        try {
            String line;
            while ((line = br.readLine()) != null) {
                String clean = sanitizeLine(line);
                if (clean == null) continue;
                byte[] bytes = (clean + "\n").getBytes(StandardCharsets.UTF_8);
                zos.write(bytes);
                written += bytes.length;
            }
        } finally {
            br.close();
        }
        return written;
    }

    static String sha256File(File f) throws IOException {
        BufferedInputStream in = new BufferedInputStream(new FileInputStream(f), 16384);
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            byte[] d = md.digest();
            StringBuilder sb = new StringBuilder(64);
            for (int i = 0; i < d.length; i++) sb.append(String.format(Locale.US, "%02x", d[i] & 0xFF));
            return sb.toString();
        } catch (Exception e) {
            throw new IOException("SHA-256 unavailable", e);
        } finally {
            in.close();
        }
    }

    static int clearAll(File dir, String activeFileName) {
        if (dir == null || !dir.isDirectory()) return 0;
        File[] files = dir.listFiles();
        if (files == null) return 0;
        int deleted = 0;
        for (File f : files) {
            if (!f.isFile()) continue;
            if (activeFileName != null && activeFileName.equals(f.getName())) continue;
            if (f.delete()) deleted++;
        }
        return deleted;
    }

    static String extractJsonField(String json, String key) {
        if (json == null || key == null) return "";
        String needle = "\"" + key + "\":\"";
        int idx = json.indexOf(needle);
        if (idx < 0) return "";
        int start = idx + needle.length();
        StringBuilder sb = new StringBuilder();
        boolean esc = false;
        for (int i = start; i < json.length(); i++) {
            char ch = json.charAt(i);
            if (esc) { sb.append(ch); esc = false; continue; }
            if (ch == '\\') { esc = true; continue; }
            if (ch == '"') break;
            sb.append(ch);
        }
        return sb.toString();
    }

    static String jsonStr(String s) {
        if (s == null) return "\"\"";
        StringBuilder sb = new StringBuilder(s.length() + 4);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '"' || ch == '\\') sb.append('\\').append(ch);
            else if (ch == '\n') sb.append("\\n");
            else if (ch == '\r') sb.append("\\r");
            else if (ch == '\t') sb.append("\\t");
            else if (ch >= 0x20) sb.append(ch);
        }
        sb.append('"');
        return sb.toString();
    }

    private DiagRecorderLogic() { }
}
