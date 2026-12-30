package com.rdx.fullscreen.usbhelper;

import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.p2p.WifiP2pGroup;
import android.net.wifi.p2p.WifiP2pInfo;
import android.net.wifi.p2p.WifiP2pManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.UUID;

/**
 * T160 wireless test P4 (replaces the T70 P1/P2 one-off probes, whose findings are in CODEX-WIRELESS.md) (Developer switch "Wireless test", off by default). Proves the first half of wireless
 * Android Auto without the dongle: the phone joins the head unit's own Wi-Fi and opens a TCP connection to it.
 * No AA session runs over Wi-Fi yet; the TCP connection is logged and closed (PASS = P4_TCP_CONNECTED).
 *  1. A Wi-Fi Direct group on the head unit (its name, passphrase and address are what the phone is given).
 *  2. During a wired session the phone asks for the car's Wi-Fi details (T70); AaSessionService answers with
 *     this group via {@link #credentials()} instead of the blank network T70 sent.
 *  3. The Android Auto wireless Bluetooth service: when the phone connects, the head unit sends the start
 *     request (address + port) and answers the phone's Wi-Fi request (wireless bootstrap, open protocol:
 *     2-byte big-endian length, 2-byte big-endian type, protobuf payload).
 *  4. A TCP listener on PORT that logs the phone's connection and its first bytes, then closes it.
 * Stays up for WINDOW_MS after the last start, then removes everything. Names, passphrases and addresses are
 * never logged, only their presence and lengths.
 */
public final class WirelessProbeService extends Service {
    static final String ACTION_START = "p4.START", ACTION_STOP = "p4.STOP";
    static final UUID AA_WIRELESS_UUID = UUID.fromString("4de17a00-52cb-11e6-bdf4-0800200c9a66");
    static final int PORT = 5288;
    static final long WINDOW_MS = 30 * 60 * 1000L;
    static final int TYPE_START_REQUEST = 1, TYPE_INFO_REQUEST = 2, TYPE_INFO_RESPONSE = 3, TYPE_PING = 8, TYPE_PONG = 9;
    private volatile BluetoothSocket btEstablished; // T200: a bootstrap channel the phone keeps during the session (no 60-s cut)
    static final int SECURITY_WPA2_PERSONAL = 8, AP_DYNAMIC = 1;
    private static final String TAG = "RDX.WIRELESS"; // T180: kept by every Collect filter (T170's RDX.P4 was not)

    /** Short status for the Settings screen. */
    static volatile String status = "off";

    /** The group the phone is given, once it is fully up (name, passphrase, BSSID and owner address known). */
    static final class Network {
        final String ssid, key, bssid, ip;
        Network(String ssid, String key, String bssid, String ip) { this.ssid = ssid; this.key = key; this.bssid = bssid; this.ip = ip; }
    }
    private static volatile Network network;
    private static final Object netLock = new Object();

    /** The group if it is fully up, else null. Callers on the AA session pass 0 (never wait). */
    static Network credentials(long waitMs) {
        long end = System.currentTimeMillis() + waitMs;
        synchronized (netLock) {
            while (network == null) {
                long left = end - System.currentTimeMillis();
                if (left <= 0) break;
                try { netLock.wait(left); } catch (InterruptedException e) { break; }
            }
            return network;
        }
    }

    static void start(Context c) { c.startService(new Intent(c, WirelessProbeService.class).setAction(ACTION_START)); }

    // ---------- T230: per-device USB / Wireless / Both / Off (operator request) ----------
    // A phone's USB serial is linked to its Bluetooth address when it asks to pair during a wired session.
    // Prefs "honda_phone_policy": "btLinks" = serial=address;... and "wirelessOff" = serial,serial
    static final String POLICY_PREFS = "honda_phone_policy", BT_LINKS = "btLinks", WIRELESS_OFF = "wirelessOff";
    static final String ACTION_POLICY_CHANGED = "p8.POLICY_CHANGED";
    /** Reconcile current persisted policy, never an old mode captured in a queued intent. */
    static void policyChanged(Context c) {
        try { c.startService(new Intent(c, WirelessProbeService.class).setAction(ACTION_POLICY_CHANGED)); }
        catch (RuntimeException e) { Log.w(TAG, "T240_BOOTSTRAP_NOTIFY_FAILED " + e.getClass().getSimpleName()); }
        AaSessionService.policyChanged(c);
    }
    static boolean ownerAllowed(Context c, String owner) {
        return HondaPhonePolicy.Wireless.allowed(owner, c.getSharedPreferences(POLICY_PREFS, MODE_PRIVATE).getString(WIRELESS_OFF, ""));
    }
    private String peerOwner(BluetoothSocket c) {
        if (c == null) return null;
        String address = null;
        try { if (c.getRemoteDevice() != null) address = c.getRemoteDevice().getAddress(); } catch (RuntimeException ignored) { }
        android.content.SharedPreferences p = getSharedPreferences(POLICY_PREFS, MODE_PRIVATE);
        return HondaPhonePolicy.Wireless.owner(Peers.parse(p.getString(BT_LINKS, "")), address, p.getString("phoneSerial", null));
    }
    private String tcpOwner() {
        BluetoothSocket client = btClient, held = btEstablished;
        String a = peerOwner(client), b = peerOwner(held);
        if ((client != null && a == null) || (held != null && b == null)) return null;
        return HondaPhonePolicy.Wireless.admissionOwner(a, b);
    }
    private void reconcilePolicy() {
        BluetoothSocket client = btClient, held = btEstablished;
        int closed = 0;
        if (client != null && !peerAllowed(client)) { if (btClient == client) btClient = null; closeQuietly(client); closed++; }
        if (held != null && !peerAllowed(held)) { if (btEstablished == held) btEstablished = null; if (held != client) { closeQuietly(held); closed++; } }
        log("T240_BOOTSTRAP_POLICY_RECONCILED closed=" + closed + " (AA channels only; HFP unchanged)");
    }
    static final class Peers {
        /** Pure: serial -> address map from "s=a;s=a". */
        static java.util.LinkedHashMap<String, String> parse(String links) {
            java.util.LinkedHashMap<String, String> m = new java.util.LinkedHashMap<String, String>();
            if (links == null) return m;
            for (String e : links.split(";")) { int i = e.indexOf('='); if (i > 0 && i < e.length() - 1) m.put(e.substring(0, i), e.substring(i + 1)); }
            return m;
        }
        static String join(java.util.Map<String, String> m) {
            StringBuilder b = new StringBuilder();
            for (java.util.Map.Entry<String, String> e : m.entrySet()) b.append(b.length() > 0 ? ";" : "").append(e.getKey()).append('=').append(e.getValue());
            return b.toString();
        }
        static boolean listed(String csv, String serial) {
            if (csv == null || serial == null) return false;
            for (String s : csv.split(",")) if (s.equals(serial)) return true;
            return false;
        }
        /**
         * Pure: may this Bluetooth peer start wireless AA? A linked device follows its own wireless setting.
         * An unlinked peer (CODEX-T230 blocker): while the main phone is not linked yet, it is most likely the owner's
         * phone, so it follows the main phone's wireless setting; once the main phone is linked, unknown phones are refused.
         */
        static boolean mayBootstrap(java.util.Map<String, String> links, String wirelessOffCsv, String address, String mainSerial) {
            if (address == null) return false;
            for (java.util.Map.Entry<String, String> e : links.entrySet())
                if (e.getValue().equalsIgnoreCase(address)) return !listed(wirelessOffCsv, e.getKey());
            if (mainSerial != null && links.containsKey(mainSerial)) return false;
            return mainSerial == null || !listed(wirelessOffCsv, mainSerial);
        }
    }
    /** Called by the wired session when a phone asks to pair: remember which Bluetooth phone this USB device is. */
    static void linkDevice(Context c, String serial, String address) {
        if (serial == null || address == null) return;
        android.content.SharedPreferences p = c.getSharedPreferences(POLICY_PREFS, MODE_PRIVATE);
        java.util.LinkedHashMap<String, String> prev = Peers.parse(p.getString(BT_LINKS, ""));
        java.util.LinkedHashMap<String, String> next = HondaPhonePolicy.Wireless.withUniqueLink(prev, serial, address);
        if (Peers.join(prev).equals(Peers.join(next))) return;
        p.edit().putString(BT_LINKS, Peers.join(next)).commit();
        log("P7_DEVICE_LINKED (USB device linked to its Bluetooth phone)");
    }
    /** Removes any Bluetooth MAC link owned by serial (prevents a USB-only dongle from blocking the phone's BT MAC). */
    static void unlinkDevice(Context c, String serial) {
        if (serial == null) return;
        android.content.SharedPreferences p = c.getSharedPreferences(POLICY_PREFS, MODE_PRIVATE);
        java.util.LinkedHashMap<String, String> prev = Peers.parse(p.getString(BT_LINKS, ""));
        if (!prev.containsKey(serial)) return;
        java.util.LinkedHashMap<String, String> next = HondaPhonePolicy.Wireless.withoutSerial(prev, serial);
        p.edit().putString(BT_LINKS, Peers.join(next)).commit();
        log("P7_DEVICE_UNLINKED (cleared stale BT link for USB-only/removed device)");
    }
    private boolean peerAllowed(BluetoothSocket c) {
        return ownerAllowed(this, peerOwner(c));
    }

    // ---------- T220: everyday wireless Android Auto (owner switch, on by default; starts with the car) ----------
    static final String ACTION_DAILY = "p4.DAILY";
    static final long DAILY_RETRY_MS = 30000;
    static final int DAILY_VARIANT = 4; // Quiet + 5 GHz, the tested combination (T200/T210); never the Bluetooth pokes
    private boolean daily;
    /** Starts everyday wireless if the owner switch is on (boot, switch on, after a retry). Safe to call repeatedly. */
    static void startDaily(Context c) {
        if (!AppSettings.feature(c, AppSettings.WIRELESS_AA)) return;
        try { c.startService(new Intent(c, WirelessProbeService.class).setAction(ACTION_DAILY)); }
        catch (RuntimeException e) { Log.w(TAG, "P4_DAILY_START_FAILED " + e.getClass().getSimpleName()); }
    }
    static final long DAILY_WATCH_MS = 30000;
    static final long BOOT_DELAY_MS = 30000; // T300: 30 s (operator: 2 min too long)
    /** T300: bumping this cancels a pending boot-delay start (a later start that proceeds, or a newer wait). */
    private static int bootDelayGen;
    /** Pure, host-tested: milliseconds still to wait after boot (0 = start now). */
    static long bootDelayLeft(long uptimeMs) { return uptimeMs >= BOOT_DELAY_MS ? 0 : BOOT_DELAY_MS - uptimeMs; }
    /** T300 (T290 car bug): scheduled on the main looper, not on this service's handler, so the boot channel reset stopping the service cannot drop it. */
    private static void scheduleBootStart(final Context app, long delayMs) {
        final int gen = ++bootDelayGen;
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() { public void run() {
            if (gen != bootDelayGen) return; // cancelled or replaced
            log("T290_BOOT_DELAY over: starting");
            startDaily(app);
        } }, delayMs);
    }
    private long dailyStartedMs;
    /** T220 (CODEX-T220 F1): every 30 s in everyday mode, reopen whatever stopped; rebuild the group if it never came up. */
    /** T320 (Fable review): the group's interface, to notice it vanishing (Wi-Fi switched off/on, driver restart). */
    private volatile String groupIface;
    private int groupMissing;
    /** Pure, host-tested: heal only after this many health checks in a row found the group interface gone. */
    static boolean groupLost(int missingChecks) { return missingChecks >= 2; }
    private final Runnable dailyWatch = new Runnable() { public void run() {
        if (!running || !daily) return;
        if (network != null && groupIface != null) {
            Boolean up = null; // null = could not tell: never counts as lost (CODEX-T320)
            try { java.net.NetworkInterface ni = java.net.NetworkInterface.getByName(groupIface); up = ni != null && ni.isUp(); } catch (Exception ignored) { }
            if (up != null) groupMissing = up ? 0 : groupMissing + 1;
            if (groupLost(groupMissing)) {
                log("P4_DAILY_HEAL group interface gone: rebuilding");
                groupMissing = 0;
                shutDown(); dailyRetry("group-lost");
                return;
            }
        }
        if (btServer == null) { log("P4_DAILY_HEAL bluetooth listener"); startBluetooth(); }
        if (tcpServer == null) { log("P4_DAILY_HEAL tcp listener"); startTcp(); }
        if (network == null && android.os.SystemClock.uptimeMillis() - dailyStartedMs > 90000) {
            log("P4_DAILY_HEAL group not ready after 90 s: rebuilding");
            shutDown(); dailyRetry("group-not-ready");
            return;
        }
        handler.postDelayed(this, DAILY_WATCH_MS);
    }};

    /** Not ready yet (Wi-Fi off, Wi-Fi Direct busy): stop this attempt and try again later, as long as the switch stays on. */
    private void dailyRetry(final String why) {
        log("P4_DAILY_RETRY in " + (DAILY_RETRY_MS / 1000) + " s why=" + why);
        final Context app = getApplicationContext();
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() { public void run() { startDaily(app); } }, DAILY_RETRY_MS);
    }

    /**
     * T200: where the phone's head-unit server is. If the head unit has joined the phone's hotspot, it is the gateway;
     * if the phone joined the head unit's Wi-Fi Direct group, it is the group client in the ARP table. Returns null if neither.
     */
    static String phoneServerAddress(Context c) {
        try {
            android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) c.getApplicationContext().getSystemService(WIFI_SERVICE);
            android.net.wifi.WifiInfo wi = wm.getConnectionInfo();
            if (wi != null && wi.getNetworkId() != -1) {
                int g = wm.getDhcpInfo() != null ? wm.getDhcpInfo().gateway : 0;
                if (g != 0) { phoneAddressSource = "phone hotspot"; return (g & 0xff) + "." + ((g >> 8) & 0xff) + "." + ((g >> 16) & 0xff) + "." + ((g >> 24) & 0xff); }
            }
        } catch (RuntimeException ignored) { }
        String arp = groupClientFromArp(readFile("/proc/net/arp"));
        if (arp != null) { phoneAddressSource = "head unit Wi-Fi"; return arp; }
        phoneAddressSource = "none";
        return null;
    }
    static volatile String phoneAddressSource = "none";
    /** Pure, host-tested: first complete (flags 0x2) ARP entry on a p2p interface. */
    static String groupClientFromArp(String table) {
        if (table == null) return null;
        for (String line : table.split("\n")) {
            String[] f = line.trim().split("[ \t]+");
            if (f.length >= 6 && f[5].startsWith("p2p") && "0x2".equals(f[2]) && f[0].matches("[0-9]+[.][0-9]+[.][0-9]+[.][0-9]+")) return f[0];
        }
        return null;
    }
    private static String readFile(String path) {
        java.io.BufferedReader r = null;
        try {
            r = new java.io.BufferedReader(new java.io.FileReader(path));
            StringBuilder b = new StringBuilder(); String l;
            while ((l = r.readLine()) != null) b.append(l).append('\n');
            return b.toString();
        } catch (IOException e) { return null; }
        finally { if (r != null) try { r.close(); } catch (IOException ignored) { } }
    }

    // ---------- T170 P5: Bluetooth trigger variants (CODEX-BT-TRIGGER.md) ----------
    static final String ACTION_SESSION_ENDED = "p5.SESSION_ENDED";
    static final String ACTION_RESTORE = "p4.RESTORE";
    /** T180: after a boot, puts back any saved Wi-Fi network a killed wireless test left paused. */
    static void restoreAfterBoot(Context c) {
        if (!AppSettings.pausedNetworks(c).isEmpty() || AppSettings.p2pChannelsSet(c) || !AppSettings.savedScanSettings(c).isEmpty()) c.startService(new Intent(c, WirelessProbeService.class).setAction(ACTION_RESTORE));
    }
    static final UUID HSP_AG_UUID = UUID.fromString("00001112-0000-1000-8000-00805f9b34fb");
    static final UUID HFP_AG_UUID = UUID.fromString("0000111f-0000-1000-8000-00805f9b34fb");
    static final long NUDGE_DELAY_MS = 5000, NUDGE_DEADLINE_MS = 3000;
    /** The phone that last asked to pair during a wired session (AaSessionService); never logged. */
    static volatile String phoneAddress;
    static void sessionEnded(Context c) { c.startService(new Intent(c, WirelessProbeService.class).setAction(ACTION_SESSION_ENDED)); }
    private boolean nudgedThisSession;
    private android.content.BroadcastReceiver uuidReceiver;
    private android.content.BroadcastReceiver diagReceiver;
    static final String HFP_DEVICE_STATE = "com.broadcom.bt.hfdevice.profile.action.CONNECTION_STATE_CHANGED";
    /** T395: during wireless AA, hands-free briefly drops and reconnects on its own (car logs: back in ~9 s). Only
     *  treat it as a real loss, and save a log, if it is STILL down after this - so transient bounces stop crying wolf. */
    static final long HFP_LOST_CONFIRM_MS = 15000;
    private volatile boolean hfpDown;
    private final Runnable hfpLostConfirm = new Runnable() { public void run() {
        if (hfpDown && AaSessionService.tcpSessionNow()) {
            log("T270_HFP_LOST during wireless AA, still down after " + (HFP_LOST_CONFIRM_MS / 1000) + " s (calls would go to the phone)");
            SettingsActivity.AutoSave.request(WirelessProbeService.this, "hfp-lost");
        }
    } };

    /**
     * T190 diagnostics (CODEX-WIRELESS3.md), registered while the test runs: every service-list reply (before any
     * filtering), pairing changes (the re-pair test), Bluetooth links, and Honda's own hands-free states. Never logs
     * addresses or names; "peer" says whether it is the phone from the wired session.
     */
    private void startDiagnostics() {
        if (diagReceiver != null) return;
        diagReceiver = new android.content.BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent in) {
                try {
                    String a = in.getAction();
                    android.bluetooth.BluetoothDevice dev = in.getParcelableExtra(android.bluetooth.BluetoothDevice.EXTRA_DEVICE);
                    String p = phoneAddress;
                    String peer = dev == null ? "none" : p == null ? "unknown" : String.valueOf(p.equalsIgnoreCase(dev.getAddress()));
                    if (android.bluetooth.BluetoothDevice.ACTION_UUID.equals(a)) {
                        android.os.Parcelable[] u = in.getParcelableArrayExtra(android.bluetooth.BluetoothDevice.EXTRA_UUID);
                        log("P6_UUID_RX peer=" + peer + " arrayPresent=" + (u != null) + " count=" + (u == null ? 0 : u.length)
                            + " hasHfpAg=" + has(u, HFP_AG_UUID) + " hasHspAg=" + has(u, HSP_AG_UUID) + " hasAa=" + has(u, AA_WIRELESS_UUID));
                    } else if (android.bluetooth.BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(a)) {
                        log("P6_BOND peer=" + peer + " old=" + in.getIntExtra(android.bluetooth.BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, -1)
                            + " new=" + in.getIntExtra(android.bluetooth.BluetoothDevice.EXTRA_BOND_STATE, -1) + " (10 none, 11 bonding, 12 bonded)");
                    } else if (android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED.equals(a)) {
                        log("P6_LINK up peer=" + peer);
                    } else if (android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(a)) {
                        log("P6_LINK down peer=" + peer);
                    } else if ("android.intent.action.PHONE_STATE".equals(a)) {
                        log("T270_CALL_STATE " + in.getStringExtra("state") + " wirelessSession=" + AaSessionService.tcpSessionNow());
                        SettingsActivity.AutoSave.request(WirelessProbeService.this, "call");
                    } else if (HFP_DEVICE_STATE.equals(a)) {
                        int st = in.getIntExtra("android.bluetooth.profile.extra.STATE", -1);
                        int was = in.getIntExtra("android.bluetooth.profile.extra.PREVIOUS_STATE", -1);
                        // T395: debounce. Hands-free bounces and reconnects on its own in ~9 s during wireless AA, so
                        // don't log/capture on the transient dip - arm a check and only fire if it is still down.
                        if (st == 2) { hfpDown = false; handler.removeCallbacks(hfpLostConfirm); }
                        else if (st == 0 && was == 2 && !"false".equals(peer) && AaSessionService.tcpSessionNow()) {
                            hfpDown = true; handler.removeCallbacks(hfpLostConfirm); handler.postDelayed(hfpLostConfirm, HFP_LOST_CONFIRM_MS);
                        }
                        int hs = in.getIntExtra("android.bluetooth.profile.extra.STATE", -1);
                        if ("true".equals(peer) && hs == 2) hondaRestored();
                        if ("true".equals(peer) && hs == 0 && hondaRestoreOwed && hondaTries == 0) handler.post(new Runnable() { public void run() { hondaRestoreStep("disconnect-confirmed"); } });
                        log("P6_HFP peer=" + peer + " old=" + in.getIntExtra("android.bluetooth.profile.extra.PREVIOUS_STATE", -1)
                            + " new=" + in.getIntExtra("android.bluetooth.profile.extra.STATE", -1) + " reason=" + in.getIntExtra("EXTRA.REASON", -1) + " (0 disconnected, 1 connecting, 2 connected, 3 disconnecting)");
                    }
                } catch (RuntimeException e) { log("P6_DIAG_ERROR " + e.getClass().getSimpleName()); }
            }
        };
        android.content.IntentFilter f = new android.content.IntentFilter();
        f.addAction(android.bluetooth.BluetoothDevice.ACTION_UUID);
        f.addAction(android.bluetooth.BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        f.addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED);
        f.addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED);
        f.addAction(HFP_DEVICE_STATE);
        f.addAction("android.intent.action.PHONE_STATE"); // T270: needs READ_PHONE_STATE (manifest)
        try { registerReceiver(diagReceiver, f); log("P6_DIAG_ON"); } catch (RuntimeException e) { diagReceiver = null; log("P6_DIAG_FAILED " + e.getClass().getSimpleName()); }
        // Does our own AA service show in the head unit's local service list (hidden getUuids)?
        try {
            BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
            Object uu = BluetoothAdapter.class.getMethod("getUuids").invoke(ad);
            android.os.Parcelable[] arr = uu instanceof android.os.Parcelable[] ? (android.os.Parcelable[]) uu : null;
            log("P6_LOCAL_RECORDS readable=" + (arr != null) + " count=" + (arr == null ? 0 : arr.length) + " hasAa=" + has(arr, AA_WIRELESS_UUID)
                + " hasHandsFree=" + has(arr, UUID.fromString("0000111e-0000-1000-8000-00805f9b34fb")));
        } catch (Exception e) { log("P6_LOCAL_RECORDS unreadable " + e.getClass().getSimpleName()); }
    }
    private void stopDiagnostics() {
        if (diagReceiver == null) return;
        try { unregisterReceiver(diagReceiver); } catch (RuntimeException ignored) { }
        diagReceiver = null;
        handler.removeCallbacks(hfpLostConfirm); hfpDown = false; // T395: drop any pending HFP-loss check
    }
    private volatile String sdpAddress;          // the phone the current SDP request is for
    private volatile int nudgeGen;               // bumped by every new session and by stop: a pending nudge from before never runs
    private volatile BluetoothSocket nudgeSocket;
    private int variant;                         // read once per run (P4_START), so listener and nudge always agree

    /** Asks the phone which Bluetooth services it offers; logs only yes/no for the ones that matter. */
    private void fetchPhoneServices(String why) {
        final String addr = phoneAddress;
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (addr == null || a == null) { log("P5_PHONE_SDP skipped (no phone seen this session) why=" + why); return; }
        sdpAddress = addr;
        try {
            final android.bluetooth.BluetoothDevice d = a.getRemoteDevice(addr);
            if (uuidReceiver == null) {
                uuidReceiver = new android.content.BroadcastReceiver() {
                    @Override public void onReceive(Context ctx, Intent in) {
                        android.bluetooth.BluetoothDevice dev = in.getParcelableExtra(android.bluetooth.BluetoothDevice.EXTRA_DEVICE);
                        String want = sdpAddress;
                        if (dev == null || want == null || !want.equalsIgnoreCase(dev.getAddress())) return;
                        android.os.Parcelable[] u = in.getParcelableArrayExtra(android.bluetooth.BluetoothDevice.EXTRA_UUID);
                        log("P5_PHONE_SDP_RESULT services=" + (u == null ? 0 : u.length) + " hasHspAg=" + has(u, HSP_AG_UUID) + " hasHfpAg=" + has(u, HFP_AG_UUID) + " hasAa=" + has(u, AA_WIRELESS_UUID));
                    }
                };
                registerReceiver(uuidReceiver, new android.content.IntentFilter(android.bluetooth.BluetoothDevice.ACTION_UUID));
            }
            log("P5_PHONE_SDP_REQUEST why=" + why + " bonded=" + (d.getBondState() == android.bluetooth.BluetoothDevice.BOND_BONDED) + " linkUp=" + linkUp(d) + " ok=" + d.fetchUuidsWithSdp());
        } catch (RuntimeException e) { log("P5_PHONE_SDP_FAILED " + e.getClass().getSimpleName()); }
    }
    private static boolean has(android.os.Parcelable[] u, UUID want) {
        if (u == null) return false;
        for (android.os.Parcelable p : u) if (p instanceof android.os.ParcelUuid && want.equals(((android.os.ParcelUuid) p).getUuid())) return true;
        return false;
    }
    /** Hidden BluetoothDevice.isConnected() (a link to the phone exists, e.g. Honda's call connection); null if unavailable. */
    private static Boolean linkUp(android.bluetooth.BluetoothDevice d) {
        try { return (Boolean) android.bluetooth.BluetoothDevice.class.getMethod("isConnected").invoke(d); } catch (Exception e) { return null; }
    }

    // ---------- T210: Honda's own hands-free reconnect (CODEX-WIRELESS3/4) ----------
    // com.honda.settings/.btservice.LocalService is exported; IBluetoothService transaction 19 =
    // connectDevice(phoneState, audioState, internetState, device): 0 disconnect, 2 connect, -1 leave alone
    // (decompiled/HondaSettings IBluetoothService.java:303-316, BluetoothState.connectDevice). Honda's state machine may refuse.
    static final String HONDA_BT_PKG = "com.honda.settings", HONDA_BT_SVC = "com.honda.settings.btservice.LocalService";
    static final String HONDA_BT_IFACE = "com.honda.settings.btmanager.IBluetoothService";
    static final int HONDA_TX_CONNECT_DEVICE = 19;
    static final long HONDA_RECONNECT_WAIT_MS = 4000;
    private android.content.ServiceConnection hondaConn;
    private IBinder hondaBinder;                              // set while a disconnect awaits its reconnect
    private android.bluetooth.BluetoothDevice hondaPending;   // the phone to reconnect
    private volatile boolean hondaRestoreOwed;                // cleared only when Honda reports the phone's calls connected
    private int hondaOp, hondaTries;
    static final int HONDA_RECONNECT_TRIES = 6;
    static final long HONDA_RETRY_MS = 5000;
    private final Runnable hondaRetry = new Runnable() { public void run() { hondaRestoreStep("retry"); } };

    private void hondaReconnect(final int gen) {
        if (hondaPending != null || hondaRestoreOwed) { log("P6_OEM_SKIPPED reason=already-running"); return; }
        if (gen != nudgeGen) { log("P6_OEM_SKIPPED reason=replugged-or-stopped"); return; }
        if (!running || network == null) { log("P6_OEM_SKIPPED reason=" + (running ? "group not ready" : "test off")); return; }
        if (callActive()) { log("P6_OEM_SKIPPED reason=call"); return; }
        if (AaSessionService.sessionActiveNow()) { log("P6_OEM_SKIPPED reason=phone-plugged-in-again"); return; }
        final String addr = phoneAddress;
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (addr == null || adapter == null) { log("P6_OEM_SKIPPED reason=" + (addr == null ? "no-phone-this-session" : "no-bt-adapter")); return; }
        final android.bluetooth.BluetoothDevice d = adapter.getRemoteDevice(addr);
        unbindHonda();
        hondaConn = new android.content.ServiceConnection() {
            final int op = ++hondaOp;
            @Override public void onServiceConnected(android.content.ComponentName n, final IBinder b) {
                log("P6_OEM_BIND ok=true");
                if (op != hondaOp || hondaRestoreOwed) { hondaBinder = b; log("P6_OEM_REBOUND (restore continues)"); return; } // a repeat callback never disconnects again
                if (gen != nudgeGen || callActive()) { log("P6_OEM_SKIPPED reason=changed-after-bind"); unbindHonda(); return; }
                hondaBinder = b; hondaPending = d; hondaRestoreOwed = true; hondaTries = 0; // from here on, calls must come back
                log("P6_OEM_HFP_REQUEST state=0 accepted=" + hondaConnect(b, 0, d));
                handler.postDelayed(hondaRetry, HONDA_RECONNECT_WAIT_MS);
            }
            @Override public void onServiceDisconnected(android.content.ComponentName n) { log("P6_OEM_SERVICE_LOST (Android rebinds it; the restore keeps retrying)"); hondaBinder = null; }
        };
        try {
            boolean ok = bindService(new Intent().setClassName(HONDA_BT_PKG, HONDA_BT_SVC), hondaConn, BIND_AUTO_CREATE);
            if (!ok) { log("P6_OEM_BIND ok=false"); hondaConn = null; }
        } catch (RuntimeException e) { log("P6_OEM_BIND_FAILED " + e.getClass().getSimpleName()); hondaConn = null; }
    }
    /** Raw Binder call (same layout as the AIDL stub); returns Honda's boolean, or null on failure. */
    private static Boolean hondaConnect(IBinder b, int phoneState, android.bluetooth.BluetoothDevice d) {
        android.os.Parcel data = android.os.Parcel.obtain(), reply = android.os.Parcel.obtain();
        try {
            data.writeInterfaceToken(HONDA_BT_IFACE);
            data.writeInt(phoneState); data.writeInt(-1); data.writeInt(-1);
            data.writeInt(1); d.writeToParcel(data, 0);
            b.transact(HONDA_TX_CONNECT_DEVICE, data, reply, 0);
            reply.readException();
            return reply.readInt() != 0;
        } catch (Exception e) { log("P6_OEM_CALL_FAILED " + e.getClass().getSimpleName()); return null; }
        finally { data.recycle(); reply.recycle(); }
    }
    /** One reconnect request while the restore is owed; retried until Honda reports the calls connected (or the tries run out). */
    private void hondaRestoreStep(String why) {
        handler.removeCallbacks(hondaRetry);
        if (!hondaRestoreOwed) return;
        IBinder b = hondaBinder; android.bluetooth.BluetoothDevice d = hondaPending;
        if (b != null && d != null) log("P6_OEM_HFP_REQUEST state=2 accepted=" + hondaConnect(b, 2, d) + " why=" + why + " try=" + (hondaTries + 1));
        else log("P6_OEM_RESTORE_WAITING binder=" + (b != null) + " why=" + why);
        if (++hondaTries < HONDA_RECONNECT_TRIES) handler.postDelayed(hondaRetry, HONDA_RETRY_MS);
        else { log("P6_OEM_RESTORE_GAVE_UP (Honda normally reconnects the phone by itself; if calls are missing, turn the car off and on)"); hondaRestoreOwed = false; hondaOp++; unbindHonda(); if (!running) { stopDiagnostics(); stopSelf(); } }
    }
    /** Honda reported the phone's calls connected: the restore is done. */
    private void hondaRestored() {
        if (!hondaRestoreOwed) return;
        hondaRestoreOwed = false;
        hondaOp++; // a late or repeated service callback from this operation can never disconnect again
        handler.removeCallbacks(hondaRetry);
        log("P6_OEM_RESTORED (calls connected again)");
        if (!running) handler.postDelayed(new Runnable() { public void run() { if (!running && !hondaRestoreOwed) { stopDiagnostics(); stopSelf(); } } }, 1500);
        hondaPending = null; hondaBinder = null;
        handler.postDelayed(new Runnable() { public void run() { if (!hondaRestoreOwed) unbindHonda(); } }, 1000);
    }
    /** Stop/destroy: one last reconnect request if still owed (Honda also reconnects known phones by itself). */
    private void finishHondaReconnect(String why) {
        if (hondaRestoreOwed && "stop".equals(why)) {
            // The test was switched off mid-restore: keep retrying (the service stays alive) until calls are back or the tries run out.
            log("P6_OEM_RESTORE_CONTINUES after stop");
            hondaRestoreStep("stop");
            return;
        }
        if (hondaRestoreOwed) {
            IBinder b = hondaBinder; android.bluetooth.BluetoothDevice d = hondaPending;
            if (b != null && d != null) log("P6_OEM_HFP_REQUEST state=2 accepted=" + hondaConnect(b, 2, d) + " why=" + why);
            hondaRestoreOwed = false;
        }
        handler.removeCallbacks(hondaRetry);
        hondaPending = null; hondaBinder = null;
        unbindHonda();
    }
    private void unbindHonda() {
        if (hondaRestoreOwed) return; // never unbind while the calls are still owed back
        if (hondaConn == null) return;
        try { unbindService(hondaConn); } catch (RuntimeException ignored) { }
        hondaConn = null;
    }

    /** True while a call (or ringing) is going on: the nudge never runs then. */
    private boolean callActive() {
        try {
            int m = ((android.media.AudioManager) getSystemService(AUDIO_SERVICE)).getMode();
            return m == android.media.AudioManager.MODE_IN_CALL || m == android.media.AudioManager.MODE_IN_COMMUNICATION || m == android.media.AudioManager.MODE_RINGTONE;
        } catch (RuntimeException e) { return true; }
    }

    /**
     * Variant 2 only, once per unplug: what the open dongles do. Opens one connection to the phone's headset (HSP AG)
     * service and closes it at once (deadline NUDGE_DEADLINE_MS). No retries, no AT commands, no audio, never during a
     * call, never touches Honda's own call connection. The phone may then open our AA service (P4_BT_PHONE_CONNECTED).
     */
    private void nudge(final int gen) {
        if (gen != nudgeGen) { log("P5_NUDGE_SKIPPED reason=replugged-or-stopped"); return; }
        if (!running || network == null) { log("P5_NUDGE_SKIPPED reason=" + (running ? "group not ready" : "test off")); return; }
        if (callActive()) { log("P5_NUDGE_SKIPPED reason=call"); return; }
        if (AaSessionService.sessionActiveNow()) { log("P5_NUDGE_SKIPPED reason=phone-plugged-in-again"); return; }
        final String addr = phoneAddress;
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (addr == null || a == null) { log("P5_NUDGE_SKIPPED reason=no-phone-this-session"); return; }
        final android.bluetooth.BluetoothDevice d = a.getRemoteDevice(addr);
        log("P5_NUDGE_START target=HSP_AG linkUp=" + linkUp(d));
        new Thread(new Runnable() { public void run() {
            final long t0 = android.os.SystemClock.uptimeMillis();
            BluetoothSocket s = null;
            try {
                s = d.createRfcommSocketToServiceRecord(HSP_AG_UUID);
                nudgeSocket = s;
                // Checked again right before connecting: a stop, a replug or a call since the decision cancels it.
                if (gen != nudgeGen || !running || callActive() || AaSessionService.sessionActiveNow()) { log("P5_NUDGE_SKIPPED reason=changed-before-connect"); return; }
                final BluetoothSocket mine = s;
                Thread deadline = new Thread(new Runnable() { public void run() {
                    try { Thread.sleep(NUDGE_DEADLINE_MS); } catch (InterruptedException e) { return; }
                    closeQuietly(mine); // close aborts a slow connect, independent of the main handler
                }}, "rdx-p5-deadline");
                deadline.start();
                s.connect();
                deadline.interrupt();
                log("P5_NUDGE_CONNECTED ms=" + (android.os.SystemClock.uptimeMillis() - t0) + " (closing at once)");
            } catch (IOException | RuntimeException e) {
                log("P5_NUDGE_FAILED " + e.getClass().getSimpleName() + " ms=" + (android.os.SystemClock.uptimeMillis() - t0));
            } finally {
                if (nudgeSocket == s) nudgeSocket = null;
                closeQuietly(s);
                log("P5_NUDGE_CLOSED");
            }
        }}, "rdx-p5-nudge").start();
    }
    static void stop(Context c) { c.startService(new Intent(c, WirelessProbeService.class).setAction(ACTION_STOP)); }

    private Handler handler;
    private WifiP2pManager p2p;
    private WifiP2pManager.Channel channel;
    private boolean groupCreated; // only a group this run created is ever removed
    private String groupName;
    private int infoTries;
    private volatile boolean running;
    private volatile BluetoothServerSocket btServer;
    private volatile ServerSocket tcpServer;
    private volatile Socket tcpClient;
    private volatile BluetoothSocket btClient;
    private volatile boolean tcpReady;

    private final Runnable windowEnd = new Runnable() { public void run() {
        if (AaSessionService.sessionActiveNow()) { log("P4_WINDOW_EXTENDED (Android Auto session running)"); handler.postDelayed(this, 5 * 60 * 1000L); return; }
        log("P4_WINDOW_ENDED"); shutDown(); startDaily(getApplicationContext());
    } };

    @Override public void onCreate() { super.onCreate(); handler = new Handler(Looper.getMainLooper()); }
    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        try {
            if (ACTION_POLICY_CHANGED.equals(action)) {
                reconcilePolicy();
                if (!running) stopSelf(startId);
                return START_NOT_STICKY;
            }
            if (ACTION_STOP.equals(action)) {
                log("P4_STOP requested"); shutDown();
                // T220: switching the Developer test off returns to everyday wireless if the owner switch is on (the owner switch clears itself before stopping).
                startDaily(getApplicationContext());
                return START_NOT_STICKY;
            }
            if (ACTION_RESTORE.equals(action)) {
                if (!running) {
                    restoreScans();
                    restoreStation();
                    if (AppSettings.p2pChannelsSet(this)) { resetChannels("boot"); handler.postDelayed(new Runnable() { public void run() { if (!running) stopSelf(); } }, 3000); }
                    else stopSelf();
                }
                return START_NOT_STICKY;
            }
            if (ACTION_SESSION_ENDED.equals(action)) {
                if (!running) { stopSelf(); return START_NOT_STICKY; }
                log("P5_SESSION_ENDED variant=" + AppSettings.WIRELESS_VARIANTS[variant]);
                BluetoothSocket held = btEstablished;
                if (held != null) { btEstablished = null; closeQuietly(held); log("P4_BT_CHANNEL_RELEASED (session ended; the phone can start again)"); }
                if (running) status = network != null ? "ready" : "starting";
                fetchPhoneServices("unplugged");
                if (AppSettings.variantHondaReconnect(variant) && !nudgedThisSession) {
                    nudgedThisSession = true;
                    final int gen = nudgeGen;
                    handler.postDelayed(new Runnable() { public void run() { hondaReconnect(gen); } }, NUDGE_DELAY_MS);
                }
                if (variant == 2 && !nudgedThisSession) {
                    nudgedThisSession = true;
                    final int gen = nudgeGen;
                    handler.postDelayed(new Runnable() { public void run() { nudge(gen); } }, NUDGE_DELAY_MS);
                }
                return daily ? START_STICKY : START_NOT_STICKY;
            }
            // T220: a null intent is a sticky restart of everyday mode.
            boolean dailyStart = ACTION_DAILY.equals(action) || action == null;
            boolean testOn = AppSettings.feature(this, AppSettings.WIRELESS_TEST);
            boolean dailyOn = AppSettings.feature(this, AppSettings.WIRELESS_AA);
            if (dailyStart && !dailyOn) { log("P4_DAILY_SKIPPED switch off"); if (!running) stopSelf(); return START_NOT_STICKY; }
            // T340: no main phone yet = nobody may use wireless, so the car's Wi-Fi is not paused for nothing.
            if (dailyStart && !running && getSharedPreferences(POLICY_PREFS, MODE_PRIVATE).getString("phoneSerial", null) == null) {
                // CODEX-T340 F4: an earlier run (e.g. before a main phone was cleared) may have left the car's Wi-Fi
                // paused or its scans slowed; put them back before stopping, like the boot restore does.
                restoreScans();
                restoreStation();
                log("P4_DAILY_SKIPPED no main phone yet (choose it in Settings > Phone & devices)"); stopSelf(); return START_NOT_STICKY;
            }
            if (!dailyStart && !testOn) { log("P4_SKIPPED switch off"); if (!daily) shutDown(); return START_NOT_STICKY; }
            // T290 (CODEX-FREEZE2 rank 3): A/B test. Everyday wireless waits until 2 min after head-unit boot, so the
            // phone and car finish their Bluetooth start-up (calls, contacts, audio) first. Logged; off by default.
            if (dailyStart && !running && AppSettings.feature(this, AppSettings.WIRELESS_BOOT_DELAY)) {
                long left = bootDelayLeft(android.os.SystemClock.elapsedRealtime());
                if (left > 0) {
                    log("T290_BOOT_DELAY waiting " + (left / 1000) + " s (uptime " + (android.os.SystemClock.elapsedRealtime() / 1000) + " s)");
                    scheduleBootStart(getApplicationContext(), left);
                    return START_STICKY; // CODEX-T300: if the process dies while waiting, the sticky restart re-enters this gate with the time left
                }
            }
            bootDelayGen++; // CODEX-T290: a start that proceeds cancels any pending boot-delay start
            if (dailyStart) daily = true;
            handler.removeCallbacks(windowEnd);
            if (!daily) handler.postDelayed(windowEnd, WINDOW_MS); // everyday mode has no time limit
            if (!running) {
                running = true;
                status = "starting";
                nudgedThisSession = false;
                variant = DAILY_VARIANT; // T290 (CODEX-T290B): the variant selector is gone; every start uses Quiet + 5 GHz
                nudgeGen++;
                log("P4_START variant=" + AppSettings.WIRELESS_VARIANTS[variant] + " windowMs=" + WINDOW_MS + " stationWifiOn=" + stationWifiOn() + " (Wi-Fi Direct needs Wi-Fi on; band is the driver's choice on 5.1)");
                // T170: Wi-Fi Direct is refused (busy) while the head unit's Wi-Fi is off (T160 car log 10:58). Say so and stop.
                if (!stationWifiOn()) {
                    log("P4_WIFI_OFF stopping (turn on Honda Settings > Wi-Fi > Network mode, then retry)");
                    boolean wasDaily = daily;
                    shutDown();
                    status = "turn on the head unit's Wi-Fi (Network)";
                    if (wasDaily) dailyRetry("wifi-off");
                    return START_NOT_STICKY;
                }
                startGroup();
                startTcp();
                startBluetooth();
                if (daily) { dailyStartedMs = android.os.SystemClock.uptimeMillis(); handler.removeCallbacks(dailyWatch); handler.postDelayed(dailyWatch, DAILY_WATCH_MS); }
            } else {
                nudgedThisSession = false; // a new wired session: one nudge after its unplug
                nudgeGen++;                // and any nudge still pending from the last unplug is cancelled
                log("P4_START window extended");
                if (daily) { dailyStartedMs = android.os.SystemClock.uptimeMillis(); handler.removeCallbacks(dailyWatch); handler.postDelayed(dailyWatch, DAILY_WATCH_MS); } // T220: a takeover of a running test gets the health check too
            }
        } catch (RuntimeException e) {
            log("P4_ERROR " + e.getClass().getSimpleName()); // never take the AA process down
        }
        return daily ? START_STICKY : START_NOT_STICKY; // T220: Android restarts everyday mode if it kills the service
    }

    // ---------- 1. Wi-Fi Direct group ----------

    private boolean channelsSet;
    private android.net.wifi.WifiManager.WifiLock wifiLock;
    static volatile boolean wifiLockHeld;
    static volatile boolean quietScansActive;

    /** mirror53: keep the Acura Wi-Fi radio awake in WIFI_MODE_FULL_HIGH_PERF while P2P Wireless AA is active. */
    private void acquireWifiLock() {
        try {
            if (wifiLock == null) {
                android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
                if (wm != null) {
                    wifiLock = wm.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Hackura:WirelessP2p");
                    wifiLock.setReferenceCounted(false);
                }
            }
            if (wifiLock != null && !wifiLock.isHeld()) {
                wifiLock.acquire();
                wifiLockHeld = true;
                log("P4_WIFILOCK_ACQUIRED mode=FULL_HIGH_PERF");
            }
        } catch (RuntimeException e) {
            log("P4_WIFILOCK_FAILED " + e.getClass().getSimpleName());
        }
    }

    private void releaseWifiLock() {
        try {
            if (wifiLock != null && wifiLock.isHeld()) {
                wifiLock.release();
                log("P4_WIFILOCK_RELEASED");
            }
        } catch (RuntimeException ignored) { }
        wifiLockHeld = false;
    }

    private void startGroup() {
        p2p = (WifiP2pManager) getSystemService(WIFI_P2P_SERVICE);
        if (p2p == null) { status = "no Wi-Fi Direct"; log("P4_NO_P2P"); return; }
        if (channel == null) channel = p2p.initialize(this, Looper.getMainLooper(), null);
        acquireWifiLock();
        if (AppSettings.variantQuiet(variant) && AppSettings.feature(this, AppSettings.WIRELESS_QUIET_SCANS)) quietScans();
        if (AppSettings.variantQuiet(variant)) pauseStation();
        if (AppSettings.variant5GHz(variant) && !AppSettings.setP2pChannelsSet(this, true)) log("P4_5GHZ_SKIPPED (recovery flag not saved)");
        else if (AppSettings.variant5GHz(variant)) {
            // The recovery flag is saved BEFORE the request, so a crash or reboot always resets the channels.
            // Hidden 5.1 API: listen on social channel 6, operate on 36 or 149 (5 GHz, non-DFS; T290 Developer choice).
            final int op = AppSettings.wirelessChannel(this);
            try {
                WifiP2pManager.class.getMethod("setWifiP2pChannels", WifiP2pManager.Channel.class, int.class, int.class, WifiP2pManager.ActionListener.class)
                    .invoke(p2p, channel, 6, op, new WifiP2pManager.ActionListener() {
                        @Override public void onSuccess() {
                            channelsSet = true; AppSettings.setP2pChannelsSet(WirelessProbeService.this, true); // re-assert: a late boot reset may have cleared it
                            log("P4_5GHZ_REQUEST accepted (operating channel " + op + "; wpa_supplicant P2P-GROUP-STARTED freq= confirms)");
                            if (running) createOurGroup(); else resetChannels("accepted-after-stop");
                        }
                        @Override public void onFailure(int reason) { AppSettings.setP2pChannelsSet(WirelessProbeService.this, false); log("P4_5GHZ_REQUEST refused reason=" + reason + " (group uses the default band)"); if (running) createOurGroup(); }
                    });
                return;
            } catch (Exception e) { AppSettings.setP2pChannelsSet(this, false); log("P4_5GHZ_REQUEST unavailable " + e.getClass().getSimpleName()); }
        }
        createOurGroup();
    }

    private void createOurGroup() {
        p2p.createGroup(channel, new WifiP2pManager.ActionListener() {
            @Override public void onSuccess() {
                groupCreated = true;
                if (!running) { log("P4_GROUP_CREATED_AFTER_STOP removing"); removeOurGroup(); return; }
                log("P4_GROUP_CREATE_ACCEPTED"); infoTries = 0; handler.postDelayed(readGroup, 1500);
            }
            @Override public void onFailure(int reason) {
                if (!running) return;
                // Never adopt or remove a group this run did not create.
                log("P4_GROUP_CREATE_FAILED reason=" + reason + " (0 error, 1 unsupported, 2 busy) - stopping");
                boolean wasDaily = daily;
                shutDown();
                if (wasDaily) dailyRetry("group-refused-" + reason);
                status = reason == 2 ? "Wi-Fi Direct busy: check Wi-Fi is on (Network), or restart the car" : "Wi-Fi Direct refused (" + reason + ")";
            }
        });
    }

    /** Polls until the group has a name, passphrase, owner BSSID and owner address (up to 20 tries, 1 s apart). */
    private final Runnable readGroup = new Runnable() { public void run() {
        if (!running || p2p == null) return;
        if (++infoTries > 20) { status = "group not ready"; log("P4_GROUP_NOT_READY"); return; }
        p2p.requestGroupInfo(channel, new WifiP2pManager.GroupInfoListener() {
            @Override public void onGroupInfoAvailable(final WifiP2pGroup g) {
                if (!running) return;
                if (g == null || !g.isGroupOwner() || g.getPassphrase() == null || g.getNetworkName() == null) { handler.postDelayed(readGroup, 1000); return; }
                p2p.requestConnectionInfo(channel, new WifiP2pManager.ConnectionInfoListener() {
                    @Override public void onConnectionInfoAvailable(WifiP2pInfo info) {
                        if (!running) return;
                        InetAddress owner = info != null ? info.groupOwnerAddress : null;
                        String bssid = interfaceMac(g.getInterface());
                        if (info == null || !info.groupFormed || owner == null || bssid == null || !tcpReady) { handler.postDelayed(readGroup, 1000); return; }
                        groupName = g.getNetworkName();
                        Network n = new Network(g.getNetworkName(), g.getPassphrase(), bssid, owner.getHostAddress());
                        synchronized (netLock) { network = n; netLock.notifyAll(); }
                        status = "ready"; // T320 (Fable review): the group name and password are never shown on screen
                        groupIface = g.getInterface(); groupMissing = 0;
                        log("P4_GROUP_READY interface=" + g.getInterface() + " ssidLength=" + n.ssid.length() + " keyLength=" + n.key.length()
                            + " bssidFromInterface=true ownerAddress=true tcpReady=true clients=" + g.getClientList().size());
                    }
                });
            }
        });
    }};

    // ---------- 4. TCP listener ----------

    private void startTcp() {
        new Thread(new Runnable() { public void run() {
            ServerSocket s;
            try { s = new ServerSocket(); s.setReuseAddress(true); s.setReceiveBufferSize(1 << 20); s.bind(new java.net.InetSocketAddress(PORT)); } // T250: 1 MB receive window rides out Wi-Fi stalls
            catch (IOException | RuntimeException e) { status = "TCP port busy"; log("P4_TCP_LISTEN_FAILED " + e.getClass().getSimpleName()); return; }
            tcpServer = s;
            tcpReady = true;
            if (!running) { tcpReady = false; try { s.close(); } catch (IOException ignored) { } return; }
            log("P4_TCP_LISTENING port=" + PORT);
            int n = 0;
            while (running && n < 200) {
                Socket c;
                try { c = s.accept(); } catch (IOException e) { if (running) log("P4_TCP_ACCEPT_ERROR " + e.getClass().getSimpleName()); break; }
                n++;
                tcpClient = c;
                if (!running) { tcpClient = null; try { c.close(); } catch (IOException ignored) { } break; }
                Network net = network;
                boolean fromGroup = net != null && sameSubnet(c.getInetAddress(), net.ip);
                if (fromGroup) status = "PHONE CONNECTED over Wi-Fi (" + n + ")";
                log("P4_TCP_CONNECTED n=" + n + " fromGroupNetwork=" + fromGroup + (fromGroup ? " (PASS: a device on the head unit's Wi-Fi reached it)" : ""));
                // T200: run Android Auto on it (the phone waits for the head unit to start the protocol).
                if (fromGroup) {
                    try {
                        c.setTcpNoDelay(true);
                        c.setKeepAlive(true);
                        c.setSendBufferSize(256 * 1024);
                        c.setTrafficClass(0x10); // IPTOS_LOWDELAY / WMM low-latency priority
                    } catch (IOException | RuntimeException ignored) { }
                    String owner = tcpOwner();
                    if (!ownerAllowed(WirelessProbeService.this, owner)) {
                        log("T240_TCP_POLICY_REFUSED (disabled or unknown/ambiguous bootstrap owner)");
                        tcpClient = null; try { c.close(); } catch (IOException ignored) { } continue;
                    }
                    if (AaSessionService.acceptPhoneSocket(WirelessProbeService.this, c, owner)) {
                        tcpClient = null;
                        status = "ANDROID AUTO over Wi-Fi (" + n + ")";
                        log("P4_TCP_HANDOFF n=" + n + " (AA session starting on the phone's Wi-Fi connection)");
                        continue; // the session owns the socket now
                    }
                    log("P4_TCP_HANDOFF_REFUSED n=" + n + " (a session is already running; closing)");
                }
                try {
                    c.setSoTimeout(5000);
                    byte[] buf = new byte[16]; int got = 0;
                    try { InputStream in = c.getInputStream(); int r; while (got < buf.length && (r = in.read(buf, got, buf.length - got)) > 0) got += r; }
                    catch (IOException ignored) { }
                    log("P4_TCP_FIRST_BYTES count=" + got);
                } catch (IOException ignored) {
                } finally { tcpClient = null; try { c.close(); } catch (IOException ignored) { } }
            }
            if (running && tcpServer == s) { tcpServer = null; tcpReady = false; try { s.close(); } catch (IOException ignored) { } } // T220: the health check reopens it
            log("P4_TCP_STOPPED");
        }}, "rdx-p4-tcp").start();
    }

    // ---------- 3. Bluetooth bootstrap ----------

    private void startBluetooth() {
        if (!running || btServer != null) return;
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            log("P4_BT_OFF (retrying in 5s)");
            handler.postDelayed(new Runnable() { public void run() { if (running && btServer == null) startBluetooth(); } }, 5000);
            return;
        }
        final BluetoothServerSocket s;
        final boolean insecure = AppSettings.variantInsecure(variant);
        try { s = insecure ? adapter.listenUsingInsecureRfcommWithServiceRecord("Android Auto", AA_WIRELESS_UUID)
                           : adapter.listenUsingRfcommWithServiceRecord("Android Auto", AA_WIRELESS_UUID); }
        catch (IOException | RuntimeException e) { log("P4_BT_LISTEN_REFUSED " + e.getClass().getSimpleName()); return; }
        btServer = s;
        log("P4_BT_LISTENING security=" + (insecure ? "insecure" : "secure"));
        startDiagnostics();
        fetchPhoneServices("start");
        new Thread(new Runnable() { public void run() {
            int n = 0;
            while (running && n < 200) {
                BluetoothSocket c;
                try { c = s.accept(); } catch (IOException e) {
                    if (running) {
                        log("P4_BT_ACCEPT_ERROR " + e.getClass().getSimpleName());
                        // T220: Bluetooth restarted (or Honda reset it): reopen the listener while the service runs.
                        handler.postDelayed(new Runnable() { public void run() { if (running && btServer == s) { btServer = null; try { s.close(); } catch (IOException ignored) { } startBluetooth(); } } }, 5000);
                    }
                    break;
                }
                n++;
                log("P4_BT_PHONE_CONNECTED n=" + n);
                btClient = c;
                final BluetoothSocket mine = c;
                handler.postDelayed(new Runnable() { public void run() { if (btClient == mine && btEstablished != mine) { log("P4_BT_SESSION_TIMEOUT"); closeQuietly(mine); } } }, 60000);
                try { bootstrap(c); }
                catch (IOException | RuntimeException e) { log("P4_BT_SESSION_ENDED " + e.getClass().getSimpleName()); }
                finally { if (btClient == c) btClient = null; if (btEstablished == c) btEstablished = null; closeQuietly(c); }
            }
            if (running && btServer == s) { btServer = null; try { s.close(); } catch (IOException ignored) { } } // T220: the health check reopens it
            log("P4_BT_STOPPED");
        }}, "rdx-p4-bt").start();
    }

    /** One phone connection: send the start request, answer the Wi-Fi request, log every message the phone sends. */
    private void bootstrap(BluetoothSocket c) throws IOException {
        Network n = network;
        if (!peerAllowed(c)) { log("P7_PEER_REFUSED (wireless is off for this device, or another device owns wireless)"); return; }
        // T230: the phone often knocks before the group is up (T220: 6 knocks in 2 s); wait up to 10 s instead of closing.
        for (int w = 0; n == null && w < 40 && running; w++) { try { Thread.sleep(250); } catch (InterruptedException e) { return; } n = network; }
        if (n == null) { log("P4_BT_NO_NETWORK (group not up after 10 s; closing)"); return; }
        if (!running || !peerAllowed(c)) { log("T240_BOOTSTRAP_POLICY_REFUSED after-network-wait"); return; }
        InputStream in = c.getInputStream();
        OutputStream out = c.getOutputStream();
        write(out, TYPE_START_REQUEST, startRequest(n.ip, PORT));
        log("P4_BT_SENT type=1 (start request, port " + PORT + ")");
        int pings = 0;
        while (running) {
            int[] header = new int[2];
            byte[] payload = read(in, header);
            if (!peerAllowed(c)) { log("T240_BOOTSTRAP_POLICY_REFUSED after-read"); return; }
            int type = header[1];
            if (type == TYPE_PING) {
                // T200: the phone keeps this channel during the session and pings on it; echo as a pong (open protocol type 8 -> 9).
                write(out, TYPE_PONG, payload);
                if (++pings <= 3 || pings % 50 == 0) log("P4_BT_PING answered n=" + pings);
                continue;
            }
            log("P4_BT_RECEIVED type=" + type + " length=" + payload.length + (type == TYPE_INFO_REQUEST ? " (Wi-Fi request)" : "")
                + (type != TYPE_INFO_REQUEST && payload.length > 0 ? " numbers=" + varintFields(payload) : ""));
            if (type == TYPE_INFO_REQUEST) {
                if (AaSessionService.tcpSessionNow()) {
                    // T200 (open-headunit holding state): answering again can make the phone re-join and drop projection.
                    log("P4_BT_INFO_REQUEST_IGNORED (Android Auto already running over Wi-Fi)");
                    continue;
                }
                write(out, TYPE_INFO_RESPONSE, infoResponse(n.ssid, n.key, n.bssid, SECURITY_WPA2_PERSONAL, AP_DYNAMIC));
                log("P4_BT_SENT type=3 (Wi-Fi details, WPA2)");
            }
            if (type == 6 || type == 7) btEstablished = c; // the phone reported its Wi-Fi state: keep this channel open
        }
    }

    // ---------- Wire format (pure, host-tested) ----------

    static byte[] frame(int type, byte[] payload) {
        byte[] f = new byte[4 + payload.length];
        f[0] = (byte) (payload.length >> 8); f[1] = (byte) payload.length;
        f[2] = (byte) (type >> 8); f[3] = (byte) type;
        System.arraycopy(payload, 0, f, 4, payload.length);
        return f;
    }
    private static void write(OutputStream out, int type, byte[] payload) throws IOException { out.write(frame(type, payload)); out.flush(); }

    /** Reads one frame; header[0] = length, header[1] = type. Payloads over 4 KB are refused (never expected). */
    static byte[] read(InputStream in, int[] header) throws IOException {
        byte[] h = readFully(in, 4);
        header[0] = ((h[0] & 0xff) << 8) | (h[1] & 0xff);
        header[1] = ((h[2] & 0xff) << 8) | (h[3] & 0xff);
        if (header[0] > 4096) throw new IOException("frame too long");
        return readFully(in, header[0]);
    }
    private static byte[] readFully(InputStream in, int n) throws IOException {
        byte[] b = new byte[n]; int got = 0;
        while (got < n) { int r = in.read(b, got, n - got); if (r < 0) throw new IOException("closed"); got += r; }
        return b;
    }

    /** WifiStartRequest: 1 = ip_address (string), 2 = port (int32). */
    static byte[] startRequest(String ip, int port) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        string(b, 1, ip); varintField(b, 2, port);
        return b.toByteArray();
    }
    /** WifiInfoResponse: 1 ssid, 2 key, 3 bssid (strings), 4 security_mode, 5 access_point_type (enums). All five always sent. */
    static byte[] infoResponse(String ssid, String key, String bssid, int security, int apType) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        string(b, 1, ssid); string(b, 2, key); string(b, 3, bssid); varintField(b, 4, security); varintField(b, 5, apType);
        return b.toByteArray();
    }
    private static void string(ByteArrayOutputStream b, int field, String s) {
        byte[] v;
        try { v = s.getBytes("UTF-8"); } catch (java.io.UnsupportedEncodingException e) { throw new IllegalStateException(e); }
        varint(b, (field << 3) | 2); varint(b, v.length); b.write(v, 0, v.length);
    }
    private static void varintField(ByteArrayOutputStream b, int field, long value) { varint(b, field << 3); varint(b, value); }
    private static void varint(ByteArrayOutputStream b, long v) {
        while ((v & ~0x7FL) != 0) { b.write((int) ((v & 0x7F) | 0x80)); v >>>= 7; }
        b.write((int) v);
    }
    /**
     * Status replies (types 6 and 7, and the version reply 5) carry status codes in different fields. Lists every
     * number field as field:value (signed int32), skipping text, so codes are visible without logging names.
     */
    static String varintFields(byte[] p) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < p.length) {
            long[] tag = readVarint(p, i); if (tag == null) break; i = (int) tag[1];
            int field = (int) (tag[0] >>> 3), wire = (int) (tag[0] & 7);
            if (wire == 0) { long[] v = readVarint(p, i); if (v == null) break; i = (int) v[1]; out.append(out.length() > 0 ? "," : "").append(field).append(':').append((int) v[0]); }
            else if (wire == 2) { long[] len = readVarint(p, i); if (len == null || len[0] < 0 || len[0] > p.length) break; i = (int) len[1] + (int) len[0]; }
            else if (wire == 5) i += 4; else if (wire == 1) i += 8; else break;
        }
        return out.length() > 0 ? out.toString() : "none";
    }
    /** {value, next index}, or null if cut short. */
    private static long[] readVarint(byte[] p, int i) {
        long v = 0; int shift = 0;
        while (i < p.length && shift < 64) { int b = p[i++] & 0xff; v |= (long) (b & 0x7F) << shift; shift += 7; if ((b & 0x80) == 0) return new long[]{v, i}; }
        return null;
    }

    /** T180 Quiet Wi-Fi: stops the head unit's own Wi-Fi from joining saved networks while the group runs; Wi-Fi stays on. */
    private void pauseStation() {
        try {
            android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            restoreStation(); // anything left from an earlier run first
            if (!AppSettings.pausedNetworks(this).isEmpty()) { log("P4_STATION_PAUSE_SKIPPED (earlier pause not restored yet)"); return; }
            java.util.List<android.net.wifi.WifiConfiguration> nets = wm.getConfiguredNetworks();
            StringBuilder ids = new StringBuilder();
            if (nets != null) for (android.net.wifi.WifiConfiguration n : nets) {
                if (n.status == android.net.wifi.WifiConfiguration.Status.DISABLED) continue; // already off: leave it as it is
                ids.append(ids.length() > 0 ? "," : "").append(n.networkId);
            }
            // The list is saved BEFORE anything is paused, so a crash or reboot can always put them back.
            if (ids.length() == 0 || !AppSettings.setPausedNetworks(this, ids.toString())) { log("P4_STATION_PAUSE_SKIPPED nothing to pause or list not saved"); return; }
            int paused = 0;
            for (String id : ids.toString().split(",")) if (wm.disableNetwork(Integer.parseInt(id))) paused++;
            boolean disc = wm.disconnect();
            log("P4_STATION_PAUSED saved=" + (nets == null ? 0 : nets.size()) + " paused=" + paused + " disconnect=" + disc);
        } catch (RuntimeException e) { log("P4_STATION_PAUSE_FAILED " + e.getClass().getSimpleName()); }
    }
    /** Puts the Wi-Fi Direct channels back to the driver's choice (0, 0); the flag clears only on confirmed success. */
    private void resetChannels(final String why) {
        channelsSet = false;
        try {
            if (p2p == null) p2p = (WifiP2pManager) getSystemService(WIFI_P2P_SERVICE);
            if (p2p == null) return;
            if (channel == null) channel = p2p.initialize(this, Looper.getMainLooper(), null);
            WifiP2pManager.class.getMethod("setWifiP2pChannels", WifiP2pManager.Channel.class, int.class, int.class, WifiP2pManager.ActionListener.class)
                .invoke(p2p, channel, 0, 0, new WifiP2pManager.ActionListener() {
                    @Override public void onSuccess() { if (!channelsSet) AppSettings.setP2pChannelsSet(WirelessProbeService.this, false); log("P4_5GHZ_RESET ok why=" + why); } // T220: never clear a newer run's flag
                    @Override public void onFailure(int reason) { log("P4_5GHZ_RESET_FAILED reason=" + reason + " why=" + why + " (kept for retry)"); }
                });
        } catch (Exception e) { log("P4_5GHZ_RESET_FAILED " + e.getClass().getSimpleName() + " why=" + why); }
    }

    /**
     * T300/mirror53: the head unit's station Wi-Fi & always-on background scanner scanned every ~10 s during wireless AA,
     * taking the single radio off the 5 GHz group channel for 5-15 s. Raises Android's scan intervals to 5 min and pauses
     * wifi_scan_always_enabled while wireless AA runs. Global settings need WRITE_SECURE_SETTINGS (granted at install);
     * exact original values are saved first and restored at stop, crash, and boot.
     */
    static final String[] SCAN_KEYS = {
        "wifi_scan_interval_p2p_connected_ms",
        "wifi_supplicant_scan_interval_ms",
        "wifi_framework_scan_interval_ms",
        "wifi_scan_always_enabled"
    };
    static final String QUIET_SCAN_MS = "300000";
    static final String[] SCAN_QUIET_VALUES = {QUIET_SCAN_MS, QUIET_SCAN_MS, QUIET_SCAN_MS, "0"};
    /** Pure, host-tested: "key=value;key=;" (empty = was unset). */
    static String encodeScanSettings(String[] keys, String[] values) { StringBuilder b = new StringBuilder(); for (int i = 0; i < keys.length; i++) b.append(keys[i]).append('=').append(values[i] == null ? "" : values[i]).append(';'); return b.toString(); }
    static String[][] decodeScanSettings(String s) {
        java.util.ArrayList<String[]> out = new java.util.ArrayList<String[]>();
        if (s != null) for (String part : s.split(";")) { int eq = part.indexOf('='); if (eq > 0) out.add(new String[]{part.substring(0, eq), part.substring(eq + 1)}); }
        return out.toArray(new String[0][]);
    }
    private void quietScans() {
        restoreScans(); // anything left from an earlier run first
        if (!AppSettings.savedScanSettings(this).isEmpty()) { log("T300_SCANS_SKIPPED earlier values not restored yet"); return; }
        try {
            android.content.ContentResolver cr = getContentResolver();
            String[] old = new String[SCAN_KEYS.length];
            for (int i = 0; i < SCAN_KEYS.length; i++) old[i] = android.provider.Settings.Global.getString(cr, SCAN_KEYS[i]);
            if (!AppSettings.setSavedScanSettings(this, encodeScanSettings(SCAN_KEYS, old))) { log("T300_SCANS_SKIPPED old values not saved"); return; }
            int ok = 0;
            for (int i = 0; i < SCAN_KEYS.length; i++) {
                if (android.provider.Settings.Global.putString(cr, SCAN_KEYS[i], SCAN_QUIET_VALUES[i])) ok++;
            }
            quietScansActive = (ok > 0);
            log("T300_SCANS_QUIETED " + ok + "/" + SCAN_KEYS.length + " intervalMs=" + QUIET_SCAN_MS + " scanAlways=0 (old " + encodeScanSettings(SCAN_KEYS, old) + ")");
        } catch (RuntimeException e) { quietScansActive = false; log("T300_SCANS_REFUSED " + e.getClass().getSimpleName() + " (needs WRITE_SECURE_SETTINGS grant)"); restoreScans(); }
    }
    private void restoreScans() {
        quietScansActive = false;
        String saved = AppSettings.savedScanSettings(this);
        if (saved.isEmpty()) return;
        int ok = 0, n = 0;
        try {
            android.content.ContentResolver cr = getContentResolver();
            for (String[] kv : decodeScanSettings(saved)) { n++; if (android.provider.Settings.Global.putString(cr, kv[0], kv[1].isEmpty() ? null : kv[1])) ok++; }
        } catch (RuntimeException e) { log("T300_SCANS_RESTORE_ERROR " + e.getClass().getSimpleName() + " (kept for retry)"); return; }
        if (ok == n) AppSettings.setSavedScanSettings(this, "");
        log("T300_SCANS_RESTORED " + ok + "/" + n + (ok == n ? "" : " (kept for retry)"));
    }

    /** Puts back exactly the networks this test paused. */
    private void restoreStation() {
        String ids = AppSettings.pausedNetworks(this);
        if (ids.isEmpty()) return;
        int ok = 0, n = 0;
        StringBuilder left = new StringBuilder();
        try {
            android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            java.util.HashSet<Integer> exist = new java.util.HashSet<Integer>();
            java.util.List<android.net.wifi.WifiConfiguration> nets = wm.getConfiguredNetworks();
            if (nets != null) for (android.net.wifi.WifiConfiguration cfg : nets) exist.add(cfg.networkId);
            for (String id : ids.split(",")) {
                n++;
                int nid; try { nid = Integer.parseInt(id.trim()); } catch (RuntimeException e) { continue; }
                // T230: a network that no longer exists can never be restored; keeping it blocked Quiet forever (T220).
                if (nets != null && !exist.contains(nid)) { log("P4_STATION_STALE_DROPPED"); continue; }
                boolean done;
                try { done = wm.enableNetwork(nid, false); } catch (RuntimeException e) { done = false; }
                if (done) ok++; else left.append(left.length() > 0 ? "," : "").append(nid);
            }
            wm.reconnect();
        } catch (RuntimeException e) { log("P4_STATION_RESTORE_ERROR " + e.getClass().getSimpleName()); left.setLength(0); left.append(ids); }
        AppSettings.setPausedNetworks(this, left.toString()); // only what failed stays listed, for the next try
        log("P4_STATION_RESTORED " + ok + "/" + n + (left.length() > 0 ? " (some kept for retry)" : ""));
    }

    private static String interfaceMac(String iface) {
        if (iface == null) return null;
        try {
            java.net.NetworkInterface ni = java.net.NetworkInterface.getByName(iface);
            byte[] m = ni != null ? ni.getHardwareAddress() : null;
            if (m == null || m.length != 6) return null;
            StringBuilder s = new StringBuilder();
            for (int i = 0; i < 6; i++) s.append(i > 0 ? ":" : "").append(String.format("%02x", m[i] & 0xff));
            return s.toString();
        } catch (Exception e) { return null; }
    }
    /** Android's Wi-Fi Direct group owner always serves a /24 (192.168.49.x on 5.1), so the first three numbers decide. */
    static boolean sameSubnet(InetAddress peer, String ownerIp) {
        if (peer == null || ownerIp == null) return false;
        String p = peer.getHostAddress(); int dot = ownerIp.lastIndexOf('.');
        return dot > 0 && p.startsWith(ownerIp.substring(0, dot + 1));
    }
    private boolean stationWifiOn() {
        try { return ((android.net.wifi.WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE)).isWifiEnabled(); } catch (RuntimeException e) { return false; }
    }
    private static void closeQuietly(BluetoothSocket s) { if (s != null) try { s.close(); } catch (IOException ignored) { } }

    /** Removes the group this run created and, best effort, the persistent profile Android 5.1 saves for it. */
    private void removeOurGroup() {
        if (!groupCreated || p2p == null || channel == null) return;
        groupCreated = false;
        if (groupName != null) { removeNamed(groupName); return; }
        // Stopped before the group was read (or created after stop): learn its name first, so its saved profile goes too.
        try {
            p2p.requestGroupInfo(channel, new WifiP2pManager.GroupInfoListener() {
                @Override public void onGroupInfoAvailable(WifiP2pGroup g) { removeNamed(g != null && g.isGroupOwner() ? g.getNetworkName() : null); }
            });
        } catch (RuntimeException e) { removeNamed(null); }
    }

    private void removeNamed(final String name) {
        try {
            p2p.removeGroup(channel, new WifiP2pManager.ActionListener() {
                @Override public void onSuccess() { log("P4_GROUP_REMOVED"); deleteProfile(name); }
                @Override public void onFailure(int reason) { log("P4_GROUP_REMOVE_FAILED reason=" + reason + " (turn the car off and on to clear it)"); }
            });
        } catch (RuntimeException e) { log("P4_GROUP_REMOVE_FAILED " + e.getClass().getSimpleName()); }
    }

    /** Hidden 5.1 API (requestPersistentGroupInfo / deletePersistentGroup): deletes only the profile with our group's name. */
    private void deleteProfile(final String name) {
        if (name == null || p2p == null || channel == null) { log("P4_PROFILE_CLEANUP skipped"); return; }
        try {
            final Class<?> lt = Class.forName("android.net.wifi.p2p.WifiP2pManager$PersistentGroupInfoListener");
            final java.lang.reflect.Method del = WifiP2pManager.class.getMethod("deletePersistentGroup", WifiP2pManager.Channel.class, int.class, WifiP2pManager.ActionListener.class);
            Object listener = java.lang.reflect.Proxy.newProxyInstance(lt.getClassLoader(), new Class<?>[]{lt}, new java.lang.reflect.InvocationHandler() {
                @Override public Object invoke(Object proxy, java.lang.reflect.Method m, Object[] args) {
                    if (!"onPersistentGroupInfoAvailable".equals(m.getName())) return null;
                    try {
                        int matched = 0;
                        for (Object o : (java.util.Collection<?>) args[0].getClass().getMethod("getGroupList").invoke(args[0])) {
                            WifiP2pGroup g = (WifiP2pGroup) o;
                            if (!name.equals(g.getNetworkName())) continue;
                            matched++;
                            int id = (Integer) WifiP2pGroup.class.getMethod("getNetworkId").invoke(g);
                            del.invoke(p2p, channel, id, new WifiP2pManager.ActionListener() {
                                @Override public void onSuccess() { log("P4_PROFILE_DELETED"); }
                                @Override public void onFailure(int reason) { log("P4_PROFILE_DELETE_FAILED reason=" + reason); }
                            });
                        }
                        log("P4_PROFILE_CLEANUP matched=" + matched);
                    } catch (Exception e) { log("P4_PROFILE_CLEANUP_FAILED " + e.getClass().getSimpleName()); }
                    return null;
                }
            });
            WifiP2pManager.class.getMethod("requestPersistentGroupInfo", WifiP2pManager.Channel.class, lt).invoke(p2p, channel, listener);
        } catch (Exception e) { log("P4_PROFILE_CLEANUP_UNAVAILABLE " + e.getClass().getSimpleName()); }
    }

    // ---------- lifecycle ----------

    private void shutDown() {
        daily = false;
        AaSessionService.stopTcpSession(this); // T200: never leave a Wi-Fi AA session running on a removed network
        boolean was = running;
        running = false;
        handler.removeCallbacksAndMessages(null);
        synchronized (netLock) { network = null; groupIface = null; groupMissing = 0; netLock.notifyAll(); }
        BluetoothServerSocket b = btServer; btServer = null;
        if (b != null) try { b.close(); } catch (IOException ignored) { }
        ServerSocket t = tcpServer; tcpServer = null; tcpReady = false;
        if (t != null) try { t.close(); } catch (IOException ignored) { }
        Socket tc = tcpClient; tcpClient = null;
        if (tc != null) try { tc.close(); } catch (IOException ignored) { }
        BluetoothSocket bc = btClient; btClient = null;
        closeQuietly(bc);
        nudgeGen++;
        BluetoothSocket ns = nudgeSocket; nudgeSocket = null;
        closeQuietly(ns);
        if (uuidReceiver != null) { try { unregisterReceiver(uuidReceiver); } catch (RuntimeException ignored) { } uuidReceiver = null; }
        finishHondaReconnect("stop"); // never leave the phone's calls disconnected
        if (!hondaRestoreOwed) stopDiagnostics(); // still needed to see the calls come back
        removeOurGroup();
        restoreScans();
        restoreStation();
        releaseWifiLock();
        if (channelsSet || AppSettings.p2pChannelsSet(this)) resetChannels("stop");
        status = "off";
        if (was) log("P4_STOPPED");
        if (!hondaRestoreOwed) stopSelf(); // otherwise the restore finishes first, then stops the service
    }

    @Override public void onDestroy() {
        if (running || groupCreated) shutDown();
        // Destroyed by Android mid-restore: one last reconnect request, then let go (Honda reconnects known phones by itself).
        finishHondaReconnect("destroy");
        releaseWifiLock();
        stopDiagnostics();
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private static void log(String s) { Log.i(TAG, s); }
}
