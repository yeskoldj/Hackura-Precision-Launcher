package com.rdx.fullscreen.usbhelper;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Which processes (or threads of one process) used the CPU between two calls. Reads /proc only, changes nothing. */
final class CpuTop {
    private final File dir;
    private final String totalPath;
    private final Map<String, Long> before = new HashMap<String, Long>();
    private long totalBefore = -1L;

    CpuTop(String dir, String totalPath) { this.dir = new File(dir); this.totalPath = totalPath; }

    /** User plus system ticks: fields 14 and 15. The name in parentheses may hold spaces. */
    static long ticks(String stat) {
        int end = stat == null ? -1 : stat.lastIndexOf(')');
        if (end < 0) return -1L;
        String[] f = stat.substring(end + 1).trim().split("\\s+");
        try { return Long.parseLong(f[11]) + Long.parseLong(f[12]); } catch (RuntimeException e) { return -1L; }
    }

    static String name(String stat) {
        int a = stat.indexOf('('), b = stat.lastIndexOf(')');
        return a < 0 || b <= a ? "?" : stat.substring(a + 1, b).replace(' ', '_');
    }

    /** First eight fields of the cpu line; guest time is already inside user time. */
    static long total(String line) {
        if (line == null || !line.startsWith("cpu ")) return -1L;
        String[] p = line.trim().split("\\s+");
        long t = 0L;
        try { for (int i = 1; i < p.length && i <= 8; i++) t += Long.parseLong(p[i]); } catch (NumberFormatException e) { return -1L; }
        return t;
    }

    /** "name=12.3% other=4.0%", largest first, on the whole-CPU scale; empty on the first call. */
    String sample(int max) {
        String[] ids = dir.list();
        long total = total(first(totalPath));
        if (ids == null || total < 0L) return "";
        final Map<String, Long> used = new HashMap<String, Long>();
        Map<String, String> names = new HashMap<String, String>();
        Map<String, Long> now = new HashMap<String, Long>();
        for (String id : ids) {
            if (id.isEmpty() || !Character.isDigit(id.charAt(0))) continue;
            String stat = first(new File(dir, id + "/stat").getPath());
            long t = ticks(stat);
            if (t < 0L) continue;
            now.put(id, t);
            Long old = before.get(id);
            if (old != null && t > old) { used.put(id, t - old); names.put(id, name(stat)); }
        }
        long span = totalBefore < 0L ? 0L : total - totalBefore;
        before.clear();
        before.putAll(now);
        totalBefore = total;
        if (span <= 0L) return "";
        List<String> order = new ArrayList<String>(used.keySet());
        Collections.sort(order, new Comparator<String>() {
            @Override public int compare(String a, String b) { return used.get(b).compareTo(used.get(a)); }
        });
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < order.size() && i < max; i++) {
            String id = order.get(i);
            // The kernel keeps 15 letters; the full package name is in cmdline.
            // A thread's cmdline is only the app's name again, so threads keep their own short name.
            String full = "task".equals(dir.getName()) ? null : first(new File(dir, id + "/cmdline").getPath());
            int z = full == null ? -1 : full.indexOf(0);
            if (z >= 0) full = full.substring(0, z);
            String n = full == null || full.isEmpty() || full.indexOf(' ') >= 0 ? names.get(id) : full;
            if (s.length() > 0) s.append(' ');
            s.append(n).append('=').append(String.format(Locale.US, "%.1f%%", used.get(id) * 100.0 / span));
        }
        return s.append(" procs=").append(now.size()).toString();
    }

    private static String first(String path) {
        BufferedReader r = null;
        try { r = new BufferedReader(new FileReader(path)); return r.readLine(); }
        catch (IOException e) { return null; }
        finally { if (r != null) try { r.close(); } catch (IOException ignored) { } }
    }
}
