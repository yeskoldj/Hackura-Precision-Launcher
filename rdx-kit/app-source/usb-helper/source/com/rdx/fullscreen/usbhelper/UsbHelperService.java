package com.rdx.fullscreen.usbhelper;

import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Set;

import com.rdx.fullscreen.projection.UsbBulkTransport;

/**
 * Headless USB permission service. Not blocked by Lock Task Mode.
 * Shows a passthrough overlay during permission requests to guide taps
 * through Honda's AA UI to the system permission dialog underneath.
 */
public final class UsbHelperService extends Service {
    private static final String TAG = "RDX.USB";
    private static final long STABLE_MS = 1000;
    private static final int MAX_RETRIES = 15;
    private static final long POLL_MS = 500;
    private static final long REQUEST_TIMEOUT_MS = 20000;

    private static final int WAITING = 0, STABILIZING = 1, REQUESTING = 2, GRANTED = 3, FAILED = 4;

    private UsbManager usbManager;
    private WindowManager wm;
    private Handler handler;

    private int phase = WAITING;
    private long targetStableSince;
    private long requestingSince;
    private String targetPath;
    private boolean targetIsAoap;
    private int attempts;
    private boolean receiverRegistered;
    private boolean detachReceiverRegistered;
    private int detachCount;
    private int attachCount;
    private boolean forceStopSucceeded;
    private HondaPhonePolicy phonePolicy;
    private boolean startupInitialized;
    private boolean aoapSwitchSent;
    private long aoapSwitchTime;

    private View permissionOverlay;
    private final ReconnectPolicy reconnect = new ReconnectPolicy();
    /** elapsedRealtime of the last START this helper issued (either branch), for the Hackura launch gate. */
    private long handoffAt = -1;
    /** T43 switch value captured when the current session was handed off; off = the tested replug path. */
    private boolean recoverySession;
    static final String ACTION_LAUNCH = "usb.LAUNCH";
    static final String ACTION_ATTACH_BROADCAST = "usb.device.ATTACH_BROADCAST";
    /** T120: Settings > Phone & devices can disable the main phone too; it is then ignored like an unlisted device. */
    static final String MAIN_DISABLED = "mainDisabled";
    /** T340: action from Settings > Phone & devices: choose the main phone on the car (only while none is set). */
    static final String ACTION_SET_MAIN = "usb.SET_MAIN_PHONE";
    static final String ACTION_LIST_DEVICES = "usb.LIST_DEVICES", ACTION_RENAME_DEVICE = "usb.RENAME_DEVICE";
    static final String ACTION_CLEAR_MAIN = "usb.CLEAR_MAIN_PHONE";
    /** T340: one line per known device, newest plugged in first, for the installer (names URL-encoded). Local log only. */
    private void logDevices() {
        SharedPreferences p = getSharedPreferences("honda_phone_policy", MODE_PRIVATE);
        String main = p.getString("phoneSerial", null), names = p.getString(HondaPhonePolicy.DEVICE_NAMES, "");
        java.util.LinkedHashMap<String, String> all = new java.util.LinkedHashMap<String, String>();
        for (String[] e : HondaPhonePolicy.parseRecent(p.getString("recentDevices", ""))) all.put(e[0], e[1]);
        if (main != null && !all.containsKey(main)) all.put(main, "");
        for (String s : HondaPhonePolicy.parseExtras(p.getString("extraSerials", ""))) if (!all.containsKey(s)) all.put(s, "");
        int i = 0;
        for (java.util.Map.Entry<String, String> e : all.entrySet()) {
            String custom = HondaPhonePolicy.nameFor(names, e.getKey());
            log("T340_DEVICE i=" + (i++) + " serial=" + e.getKey() + " main=" + e.getKey().equals(main)
                + " product=" + Uri.encode(e.getValue()) + " name=" + Uri.encode(custom == null ? "" : custom));
        }
        log("T340_DEVICES_END count=" + i + " setup=" + setupMode(this));
    }
    static boolean setupMode(Context c) {
        SharedPreferences p = c.getSharedPreferences("honda_phone_policy", MODE_PRIVATE);
        return HondaPhonePolicy.setupMode(p.getString("phoneSerial", null), p.getBoolean(HondaPhonePolicy.LEGACY_ANY_PHONE, false));
    }
    static boolean mainDisabled(Context c, String serial) {
        SharedPreferences p = c.getSharedPreferences("honda_phone_policy", MODE_PRIVATE);
        return serial != null && p.getBoolean(MAIN_DISABLED, false) && serial.equals(p.getString("phoneSerial", null));
    }
    private static final long ATTACH_WAIT_MS = 1500;
    /** Device path already started or switched from an attach (paths never repeat within a boot). */
    private String attachHandled;
    private boolean sessionEndReceiverRegistered;

    /** Session end reports from AaSessionService; dynamic so a stopped helper is never restarted. */
    private final BroadcastReceiver sessionEndReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context ctx, Intent intent) {
            if (intent == null || !AaSessionService.ACTION_SESSION_ENDED.equals(intent.getAction())) return;
            // Only a prompt: the decision uses same-process session state, so a spoofed or
            // duplicated broadcast cannot trigger a restart.
            reconcileSession("broadcast generation=" + intent.getIntExtra("generation", -1));
        }
    };

    private final BroadcastReceiver usbEventReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context ctx, Intent intent) {
            String action = intent.getAction();
            UsbDevice device = (UsbDevice) intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
            String path = device != null ? device.getDeviceName() : "null";
            int vid = device != null ? device.getVendorId() : -1;
            int pid = device != null ? device.getProductId() : -1;
            if ("android.hardware.usb.action.USB_DEVICE_DETACHED".equals(action)) {
                detachCount++;
                CommunityVehicle.event("USB");
                log("*** USB_DEVICE_DETACHED #" + detachCount + " path=" + path
                    + " vid=" + Integer.toHexString(vid) + " pid=" + Integer.toHexString(pid));
            } else if ("android.hardware.usb.action.USB_DEVICE_ATTACHED".equals(action)) {
                attachCount++;
                log("*** USB_DEVICE_ATTACHED #" + attachCount + " path=" + path
                    + " vid=" + Integer.toHexString(vid) + " pid=" + Integer.toHexString(pid));
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        usbManager = (UsbManager) getSystemService(USB_SERVICE);
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        handler = new Handler();

        IntentFilter usbFilter = new IntentFilter();
        usbFilter.addAction("android.hardware.usb.action.USB_DEVICE_DETACHED");
        usbFilter.addAction("android.hardware.usb.action.USB_DEVICE_ATTACHED");
        registerReceiver(usbEventReceiver, usbFilter);
        detachReceiverRegistered = true;
        registerReceiver(sessionEndReceiver, new IntentFilter(AaSessionService.ACTION_SESSION_ENDED));
        sessionEndReceiverRegistered = true;

        log("=== Service started v5 uid=" + android.os.Process.myUid()
            + " pid=" + android.os.Process.myPid() + " ===");
        log("Transport: writeTimeout=30s retries=10+halt-clear readDeadline=30s drain=yes settle=500ms");

        // Read before any USB/startup side effects, including sticky/null-intent restarts.
        phonePolicy = loadPolicy();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        log("onStartCommand phase=" + phase + " action=" + action);

        if ("usb.CONFIGURE_HONDA_NEVER".equals(action) || "usb.CONFIGURE_LEGACY".equals(action)) {
            if (startupInitialized) {
                log("POLICY_REJECTED: stop the helper service before changing policy");
                return START_STICKY;
            }
            String serial = "usb.CONFIGURE_HONDA_NEVER".equals(action)
                ? intent.getStringExtra("phoneSerial") : null;
            if ("usb.CONFIGURE_HONDA_NEVER".equals(action) && !HondaPhonePolicy.isValidSerial(serial)) {
                log("POLICY_REJECTED: explicit valid phoneSerial required");
                stopSelf();
                return START_NOT_STICKY;
            }
            SharedPreferences prefs = getSharedPreferences("honda_phone_policy", MODE_PRIVATE);
            // T90: every Start re-sends the same main phone; only a different (or no) main phone clears the extras.
            boolean keepExtras = HondaPhonePolicy.keepsExtras(prefs.getString("phoneSerial", null), serial);
            // T340: only the explicit legacy command keeps the old any-phone mode; no main phone otherwise means setup mode.
            SharedPreferences.Editor edit = prefs.edit().putString("phoneSerial", serial).putBoolean(HondaPhonePolicy.LEGACY_ANY_PHONE, serial == null);
            if (!keepExtras) edit.remove("extraSerials"); // a new main phone starts with no extras
            boolean saved = edit.commit();
            log("POLICY_EXTRAS " + (keepExtras ? "kept" : "cleared"));
            if (!saved) {
                log("POLICY_REJECTED: configuration was not persisted");
                stopSelf();
                return START_NOT_STICKY;
            }
            phonePolicy = loadPolicy();
        }
        // T340: the owner picks the main phone in Settings > Phone & devices. Only from setup mode: nothing was taken
        // over yet, so the search can simply start again with the new phone (no session to disturb).
        if (ACTION_SET_MAIN.equals(action)) {
            String chosen = intent.getStringExtra("phoneSerial");
            SharedPreferences p = getSharedPreferences("honda_phone_policy", MODE_PRIVATE);
            if (!HondaPhonePolicy.canChooseMain(p.getString("phoneSerial", null), p.getBoolean(HondaPhonePolicy.LEGACY_ANY_PHONE, false), chosen)) {
                log("POLICY_REJECTED: the main phone can be chosen on the car only while none is set");
                return START_STICKY;
            }
            // T340 (CODEX-T340 F2): only a device plugged in right now can be chosen, so a stale history entry or a
            // non-present serial cannot become the main phone.
            if (!isConnectedSerial(chosen)) {
                log("POLICY_REJECTED: that device is not plugged in now; plug it in and choose again");
                return START_STICKY;
            }
            String cleanedOff = SettingsActivity.DeviceMode.setListed(p.getString(WirelessProbeService.WIRELESS_OFF, ""), chosen, false);
            boolean saved = p.edit().putString("phoneSerial", chosen).remove("extraSerials").remove(MAIN_DISABLED)
                .remove(HondaPhonePolicy.LEGACY_ANY_PHONE)
                .putString(WirelessProbeService.WIRELESS_OFF, cleanedOff).commit();
            phonePolicy = loadPolicy();
            log("HONDA_PHONE_NEVER_V1: main phone chosen in Settings saved=" + saved);
            if (!saved) return START_STICKY;
            phase = WAITING;
            targetPath = null;
            attempts = 0;
            aoapSwitchSent = false;
            attachHandled = null;
            if (startupInitialized) { handler.removeCallbacks(pollRunnable); handler.post(pollRunnable); }
            WirelessProbeService.policyChanged(this);
            WirelessProbeService.startDaily(this);
            // Not yet initialized: falls through to the normal start-up below, now in phone-scoped mode.
            if (startupInitialized) return START_STICKY;
        }
        // T340 (CODEX-T340 F2): undo a wrong main-phone choice on the car, with no laptop: back to setup mode.
        if (ACTION_CLEAR_MAIN.equals(action)) {
            SharedPreferences p = getSharedPreferences("honda_phone_policy", MODE_PRIVATE);
            boolean saved = p.edit().remove("phoneSerial").remove("extraSerials").remove(MAIN_DISABLED)
                .remove(HondaPhonePolicy.LEGACY_ANY_PHONE)
                .remove(WirelessProbeService.BT_LINKS)
                .remove(WirelessProbeService.WIRELESS_OFF).commit();
            phonePolicy = loadPolicy();
            // Stop taking over any phone right now and return to listing only.
            WirelessProbeService.stop(this);
            phase = WAITING; targetPath = null; attempts = 0; aoapSwitchSent = false; attachHandled = null;
            if (startupInitialized) { handler.removeCallbacks(pollRunnable); handler.post(pollRunnable); }
            log("T340_MAIN_PHONE_CLEARED saved=" + saved + " (back to setup mode)");
            return START_STICKY;
        }
        // T340: the laptop installer's Phone & devices window: list the devices (one log line each) and rename them.
        if (ACTION_LIST_DEVICES.equals(action)) {
            // CODEX-T340 F3: record any device connected right now first, so a device plugged in while a session was
            // active (or while the helper was stopped) still appears in the list.
            try { for (UsbDevice d : usbManager.getDeviceList().values()) rememberDevice(d); } catch (RuntimeException e) { log("LIST_ENUM_FAILED " + e.getClass().getSimpleName()); }
            logDevices();
            return START_STICKY;
        }
        if (ACTION_RENAME_DEVICE.equals(action)) {
            SharedPreferences p = getSharedPreferences("honda_phone_policy", MODE_PRIVATE);
            String next = HondaPhonePolicy.withName(p.getString(HondaPhonePolicy.DEVICE_NAMES, ""), intent.getStringExtra("phoneSerial"), intent.getStringExtra("name"));
            if (next == null) log("T340_DEVICE_RENAME_REJECTED (serial or name not accepted)");
            else log("T340_DEVICE_RENAMED saved=" + p.edit().putString(HondaPhonePolicy.DEVICE_NAMES, next).commit());
            return START_STICKY;
        }
        // T41: extra allowed phones, managed by explicit ADB commands; each needs Honda Disabled/Never.
        if ("usb.ADD_PHONE".equals(action) || "usb.REMOVE_PHONE".equals(action)) {
            String extra = intent.getStringExtra("phoneSerial");
            android.content.SharedPreferences p = getSharedPreferences("honda_phone_policy", MODE_PRIVATE);
            if (!HondaPhonePolicy.isValidSerial(extra) || p.getString("phoneSerial", null) == null) {
                log("POLICY_REJECTED: extra phone needs a valid serial and a configured main phone");
            } else {
                String cur = p.getString("extraSerials", "");
                String next = "usb.ADD_PHONE".equals(action) ? HondaPhonePolicy.withExtra(cur, extra) : HondaPhonePolicy.withoutExtra(cur, extra);
                boolean saved = p.edit().putString("extraSerials", next).commit();
                phonePolicy = loadPolicy();
                log("POLICY_EXTRA_PHONES " + action.substring(4) + " saved=" + saved + " extras=" + phonePolicy.extraCount());
            }
            return START_STICKY;
        }
        // T400: forget a device entirely (laptop installer's Phone & devices > Remove) — drop it from the recent
        // history, the custom names and the extra-phones list. The main phone cannot be forgotten (change or clear it first).
        if ("usb.FORGET_DEVICE".equals(action)) {
            String serial = intent.getStringExtra("phoneSerial");
            android.content.SharedPreferences p = getSharedPreferences("honda_phone_policy", MODE_PRIVATE);
            if (!HondaPhonePolicy.isValidSerial(serial)) {
                log("T400_DEVICE_FORGET_REJECTED (invalid serial)");
            } else if (serial.equals(p.getString("phoneSerial", null))) {
                log("T400_DEVICE_FORGET_REJECTED (cannot forget the main phone; change or clear it first)");
            } else {
                String recent = HondaPhonePolicy.withoutRecent(p.getString("recentDevices", ""), serial);
                String extras = HondaPhonePolicy.withoutExtra(p.getString("extraSerials", ""), serial);
                String names = HondaPhonePolicy.withName(p.getString(HondaPhonePolicy.DEVICE_NAMES, ""), serial, "");
                if (names == null) names = p.getString(HondaPhonePolicy.DEVICE_NAMES, "");
                String cleanedOff = SettingsActivity.DeviceMode.setListed(p.getString(WirelessProbeService.WIRELESS_OFF, ""), serial, false);
                boolean saved = p.edit().putString("recentDevices", recent).putString("extraSerials", extras)
                    .putString(HondaPhonePolicy.DEVICE_NAMES, names)
                    .putString(WirelessProbeService.WIRELESS_OFF, cleanedOff).commit();
                WirelessProbeService.unlinkDevice(this, serial);
                phonePolicy = loadPolicy();
                log("T400_DEVICE_FORGOTTEN saved=" + saved);
            }
            return START_STICKY;
        }
        if (!startupInitialized) {
            startupInitialized = true;
            if (phonePolicy.isCooperative()) {
                log("HONDA_PHONE_NEVER_V1: phone-scoped policy loaded; Honda preference is operator asserted");
            } else if (setupMode(this)) {
                log("T340_SETUP_MODE: no main phone yet; plugged-in devices are only listed in Settings, Honda is left alone");
            } else {
                tryForceStopHonda();
                tryVbusReset("VBUS_DATA_RESET");
            }
            handler.post(pollRunnable);
        }

        // Hackura icon with a phone plugged in but no AA session: search again from scratch
        // (normal stable/permission/AOAP path). Never while a session is starting or running.
        if (ACTION_LAUNCH.equals(action)) {
            String refused = launchRefusal(SystemClock.elapsedRealtime());
            if (refused != null) {
                log("LAUNCH refused: " + refused);
                tell("Android Auto not started: " + refused);
                return START_STICKY;
            }
            phase = WAITING;
            targetPath = null;
            attempts = 0;
            aoapSwitchSent = false;
            removePermissionOverlay();
            handler.removeCallbacks(pollRunnable);
            handler.post(pollRunnable);
            log("LAUNCH from Hackura: polling for the phone");
            tell("Starting Android Auto…");
            return START_STICKY;
        }

        if ("usb.HONDA_STOPPED".equals(action)) {
            if (phonePolicy.isCooperative()) {
                log("HONDA_STOPPED ignored in cooperative mode");
                return START_STICKY;
            }
            if (!forceStopSucceeded) {
                forceStopSucceeded = true;
                log("HONDA_STOPPED: user confirmed Honda is force-stopped — Path A active");
            }
            return START_STICKY;
        }

        if ("usb.device.AUTO_GRANTED".equals(action)) {
            UsbDevice device = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
            if (device != null && device.getDeviceName().equals(attachHandled)) {
                log("AUTO_GRANTED: " + device.getDeviceName() + " already handled from the broadcast");
                return START_STICKY;
            }
            handleAttached(device);
            return START_STICKY;
        }

        if (ACTION_ATTACH_BROADCAST.equals(action)) {
            final String name = intent.getStringExtra("devicePath");
            if (name == null) return START_STICKY;
            // The broadcast comes before Android grants the default's permission and starts UsbAttachActivity.
            handler.postDelayed(new Runnable() { public void run() {
                if (name.equals(attachHandled)) { log("ATTACH_BROADCAST " + name + " not needed: already handled"); return; }
                UsbDevice device = usbManager.getDeviceList().get(name);
                if (device == null) { log("ATTACH_BROADCAST " + name + " gone"); return; }
                if (!usbManager.hasPermission(device)) { log("ATTACH_BROADCAST " + name + " no permission yet"); return; }
                if (UsbBulkTransport.isAllowedPhone(device) && phase == GRANTED) { log("ATTACH_BROADCAST " + name + " not needed: session started"); return; }
                log("ATTACH_BROADCAST " + name + " used: the activity did not run (car moving?)");
                handleAttached(device);
            }}, ATTACH_WAIT_MS);
            return START_STICKY;
        }

        return START_STICKY;
    }

    /** One attached device with its permission: start AA, or switch it into accessory mode. */
    private void handleAttached(UsbDevice device) {
        if (device != null && !policyAllows(device)) {
            log("POLICY_REJECTED: attached device identity does not match configured phone");
            return;
        }
        if (device != null && usbManager.hasPermission(device)) {
            if (UsbBulkTransport.isAllowedPhone(device)) {
                if (phase == GRANTED) {
                    log("AUTO_GRANTED: AOAP device " + device.getDeviceName()
                        + " — session already started, ignoring");
                    return;
                }
                log("AUTO_GRANTED: AOAP device " + device.getDeviceName());
                attachHandled = device.getDeviceName();
                phase = GRANTED;
                removePermissionOverlay();
                startAaSession(device);
            } else if (switchCandidate(device) && rawPolicyAllows(device)) {
                log("AUTO_GRANTED: non-AOAP phone " + device.getDeviceName()
                    + " vid=" + Integer.toHexString(device.getVendorId())
                    + " — switching to AOAP mode");
                if (switchToAoap(device)) {
                    attachHandled = device.getDeviceName();
                    phase = WAITING;
                    targetPath = null;
                    aoapSwitchSent = true;
                    aoapSwitchTime = SystemClock.elapsedRealtime();
                } else {
                    log("AOAP switch failed — staying in poll mode");
                }
            } else {
                log("AUTO_GRANTED: unknown device vid="
                    + Integer.toHexString(device.getVendorId()) + " — ignoring");
            }
        } else {
            log("AUTO_GRANTED: but hasPermission=false, falling back to poll/request");
        }
    }

    /**
     * T102: USB_DEVICE_ATTACHED as a broadcast. While the car moves Android refuses UsbAttachActivity (no
     * AUTOMOTIVE_STATE_SERVICE), but it still sends this broadcast and still grants a saved default its permission.
     * Only the main phone and Add-Phone devices wake the helper, and only with the switch on.
     */
    public static final class AttachReceiver extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            try {
                if (!"android.hardware.usb.action.USB_DEVICE_ATTACHED".equals(intent.getAction())) return;
                UsbDevice sent = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                if (sent == null || !AppSettings.feature(context, AppSettings.DRIVE_START)) return;
                // Identity from UsbManager, never from the intent.
                UsbDevice device = ((UsbManager) context.getSystemService(USB_SERVICE)).getDeviceList().get(sent.getDeviceName());
                if (device == null) return;
                SharedPreferences p = context.getSharedPreferences("honda_phone_policy", MODE_PRIVATE);
                String phone = p.getString("phoneSerial", null);
                if (phone == null && HondaPhonePolicy.setupMode(null, p.getBoolean(HondaPhonePolicy.LEGACY_ANY_PHONE, false))) {
                    // T340 setup mode: wake the helper only so it lists the device in Settings; it takes nothing over.
                    context.startService(new Intent(context, UsbHelperService.class));
                    return;
                }
                if (phone == null || !new HondaPhonePolicy(phone, p.getString("extraSerials", "")).allows(device.getSerialNumber())
                    || mainDisabled(context, device.getSerialNumber())) return;
                context.startService(new Intent(context, UsbHelperService.class).setAction(ACTION_ATTACH_BROADCAST)
                    .putExtra("devicePath", device.getDeviceName()));
            } catch (RuntimeException e) { Log.w("RDX.USB", "ATTACH_RECEIVER_FAILED " + e.getClass().getSimpleName()); }
        }
    }

    private HondaPhonePolicy loadPolicy() {
        android.content.SharedPreferences p = getSharedPreferences("honda_phone_policy", MODE_PRIVATE);
        return new HondaPhonePolicy(p.getString("phoneSerial", null), p.getString("extraSerials", ""));
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            if (phase == GRANTED || phase == FAILED) return;
            tick();
            handler.postDelayed(this, POLL_MS);
        }
    };

    private void tick() {
        HashMap<String, UsbDevice> devices;
        try {
            devices = usbManager.getDeviceList();
        } catch (RuntimeException e) {
            log("ERROR getDeviceList: " + e);
            return;
        }

        // T340: every plugged-in device is listed in Settings (any brand), so more phones can be switched on. A device
        // that was unplugged is recorded again when it comes back, so the list stays newest-plugged-in first.
        java.util.HashSet<String> present = new java.util.HashSet<String>();
        for (UsbDevice d : devices.values()) { try { String s = d.getSerialNumber(); if (s != null) present.add(s); } catch (RuntimeException ignored) { } }
        remembered.retainAll(present);
        for (UsbDevice d : devices.values()) rememberDevice(d);
        if (setupMode(this)) return; // list only, never take over
        UsbDevice target = null;
        targetIsAoap = false;
        for (UsbDevice d : devices.values()) {
            if (UsbBulkTransport.isAllowedPhone(d) && policyAllows(d)) {
                target = d;
                targetIsAoap = true;
                break;
            }
        }
        if (target == null && !aoapSwitchSent) {
            for (UsbDevice d : devices.values()) {
                if (switchCandidate(d) && rawPolicyAllows(d)) {
                    target = d;
                    targetIsAoap = false;
                    break;
                }
            }
        }

        long now = SystemClock.elapsedRealtime();

        if (target == null) {
            if (aoapSwitchSent && (now - aoapSwitchTime) > 10000) {
                CommunityVehicle.event("TIMEOUT");
                log("AOAP switch timeout — phone did not re-enumerate in 10s, resetting");
                aoapSwitchSent = false;
            }
            if (phase == STABILIZING) {
                log("Device disconnected during stabilization");
                phase = WAITING;
                targetPath = null;
            } else if (phase == REQUESTING) {
                log("Device disconnected while permission request pending — resetting to WAITING");
                phase = WAITING;
                targetPath = null;
                removePermissionOverlay();
            }
            return;
        }

        if (phase == REQUESTING && requestingSince > 0 && (now - requestingSince) > REQUEST_TIMEOUT_MS) {
            log("Permission request timed out after " + (now - requestingSince) + "ms — resetting to WAITING");
            phase = WAITING;
            targetPath = null;
            removePermissionOverlay();
        }

        String path = target.getDeviceName();

        if (phase == WAITING) {
            targetStableSince = now;
            targetPath = path;
            phase = STABILIZING;
            log((targetIsAoap ? "AOAP" : "Non-AOAP") + " device detected: vid="
                + Integer.toHexString(target.getVendorId())
                + " pid=" + Integer.toHexString(target.getProductId())
                + " path=" + path);
            return;
        }

        if (phase == STABILIZING) {
            if (!path.equals(targetPath)) {
                log("Re-enumeration detected: " + targetPath + " -> " + path);
                targetStableSince = now;
                targetPath = path;
                return;
            }
            long stable = now - targetStableSince;
            if (stable >= STABLE_MS) {
                if (usbManager.hasPermission(target)) {
                    if (targetIsAoap) {
                        phase = GRANTED;
                        log("Already has permission for AOAP " + path);
                        startAaSession(target);
                    } else {
                        log("Already has permission for non-AOAP " + path + " — AOAP switch");
                        if (switchToAoap(target)) {
                            attachHandled = target.getDeviceName();
                            phase = WAITING;
                            targetPath = null;
                            aoapSwitchSent = true;
                            aoapSwitchTime = SystemClock.elapsedRealtime();
                        } else {
                            log("AOAP switch failed — continuing poll");
                        }
                    }
                    return;
                }
                if (PermissionClickService.usbDialogActive) {
                    log("SystemUI USB confirm/permission dialog already active — waiting instead of spawning duplicate requestPermission");
                    return;
                }
                attempts++;
                log("Connection stable " + stable + "ms. Requesting permission (attempt "
                    + attempts + "/" + MAX_RETRIES + ") for " + path
                    + " detachCount=" + detachCount + " attachCount=" + attachCount);
                doRequest(target);
            }
        }
    }

    private void showPermissionOverlay() {
        if (permissionOverlay != null) return;

        TextView tv = new TextView(this);
        tv.setText("\n\n\n     >>> TAP 'OK' ON THE PERMISSION DIALOG <<<\n\n"
            + "     A USB permission dialog is behind this overlay.\n"
            + "     Your taps pass through to it.\n\n"
            + "     Tap the RIGHT side of the center of the screen.\n\n"
            + "     Attempt " + attempts + " of " + MAX_RETRIES);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(20);
        tv.setBackgroundColor(Color.argb(180, 0, 0, 0));
        tv.setPadding(40, 0, 40, 0);

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        );
        params.gravity = Gravity.TOP | Gravity.LEFT;

        try {
            wm.addView(tv, params);
            permissionOverlay = tv;
            log("Permission assist overlay shown (FLAG_NOT_TOUCHABLE — taps pass through)");
        } catch (Exception e) {
            log("Failed to show permission overlay: " + e);
        }
    }

    private void removePermissionOverlay() {
        if (permissionOverlay != null) {
            try { wm.removeView(permissionOverlay); } catch (Exception ignored) {}
            permissionOverlay = null;
            log("Permission assist overlay removed");
        }
    }

    private void doRequest(UsbDevice device) {
        if (!policyAllows(device)) { log("POLICY_REJECTED: permission request identity"); return; }
        phase = REQUESTING;
        requestingSince = SystemClock.elapsedRealtime();

        if (receiverRegistered) {
            try { unregisterReceiver(resultReceiver); } catch (Exception ignored) { }
            receiverRegistered = false;
        }

        String action = getPackageName() + ".USB_PERM." + SystemClock.elapsedRealtime();
        registerReceiver(resultReceiver, new IntentFilter(action));
        receiverRegistered = true;

        Intent cb = new Intent(action);
        cb.setPackage(getPackageName());
        PendingIntent pi = PendingIntent.getBroadcast(this, 0, cb,
            PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_CANCEL_CURRENT);

        // T70: the full-screen "TAP OK" hint is retired (operator request); the auto-clicker handles the popup.
        log("Calling UsbManager.requestPermission for " + device.getDeviceName());
        usbManager.requestPermission(device, pi);
        log("requestPermission returned; overlay guides tap to OK button");
    }

    private void tryDirectGrant(UsbDevice device) {
        log("Attempting direct grantDevicePermission via reflection...");
        try {
            Class<?> smClass = Class.forName("android.os.ServiceManager");
            Method getService = smClass.getMethod("getService", String.class);
            android.os.IBinder binder = (android.os.IBinder) getService.invoke(null, "usb");
            if (binder == null) {
                log("  ServiceManager.getService('usb') returned null");
                return;
            }
            Class<?> stubClass = Class.forName("android.hardware.usb.IUsbManager$Stub");
            Method asInterface = stubClass.getMethod("asInterface", android.os.IBinder.class);
            Object service = asInterface.invoke(null, binder);

            Method grant = service.getClass().getMethod("grantDevicePermission",
                UsbDevice.class, int.class);
            grant.invoke(service, device, android.os.Process.myUid());
            log("  grantDevicePermission call returned (no exception!)");

            if (usbManager.hasPermission(device)) {
                log("  DIRECT GRANT SUCCEEDED — hasPermission=true");
                phase = GRANTED;
            } else {
                log("  Call returned but hasPermission still false");
            }
        } catch (Exception e) {
            log("  Direct grant failed: " + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private final BroadcastReceiver resultReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context ctx, Intent intent) {
            if (receiverRegistered) {
                try { unregisterReceiver(this); } catch (Exception ignored) { }
                receiverRegistered = false;
            }

            boolean granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false);
            UsbDevice device = (UsbDevice) intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
            if (device != null && !policyAllows(device)) {
                log("POLICY_REJECTED: permission callback identity");
                phase = WAITING;
                targetPath = null;
                removePermissionOverlay();
                return;
            }
            boolean verified = device != null && usbManager.hasPermission(device);

            StringBuilder extras = new StringBuilder();
            Bundle b = intent.getExtras();
            if (b != null) {
                Set<String> keys = b.keySet();
                for (String key : keys) {
                    extras.append(key).append("=").append(b.get(key)).append(" ");
                }
            }
            log("Permission callback: granted=" + granted + " verified=" + verified
                + (device != null ? " path=" + device.getDeviceName() : " device=null")
                + " detachCount=" + detachCount + " attachCount=" + attachCount);
            log("  All extras: " + extras.toString().trim());

            if (granted && verified) {
                removePermissionOverlay();
                if (UsbBulkTransport.isAllowedPhone(device)) {
                    phase = GRANTED;
                    log("SUCCESS: USB permission for AOAP device on attempt " + attempts);
                    startAaSession(device);
                } else if (switchCandidate(device) && rawPolicyAllows(device)) {
                    log("SUCCESS: USB permission for non-AOAP phone on attempt " + attempts);
                    if (switchToAoap(device)) {
                        attachHandled = device.getDeviceName();
                        phase = WAITING;
                        targetPath = null;
                        aoapSwitchSent = true;
                        aoapSwitchTime = SystemClock.elapsedRealtime();
                    } else {
                        log("AOAP switch failed after permission grant");
                        phase = WAITING;
                    }
                } else {
                    log("Permission granted but " + (switchCandidate(device)
                        ? "Honda not stopped — AOAP switch skipped" : "unknown device") + " — ignoring");
                    phase = WAITING;
                }
            } else if (attempts >= MAX_RETRIES) {
                removePermissionOverlay();
                phase = FAILED;
                log("FAILED after " + MAX_RETRIES + " attempts.");
                if (device != null && !phonePolicy.isCooperative()) {
                    tryDirectGrant(device);
                }
            } else {
                removePermissionOverlay();
                log("Denied (attempt " + attempts + "). Retrying faster...");
                phase = WAITING;
                targetPath = null;
            }
        }
    };

    /** Single gate for every handoff. Refused while disabled, active or cooling down. */
    private void startAaSession(UsbDevice device) {
        if (!policyAllows(device)) { log("POLICY_REJECTED: session identity"); return; }
        recoverySession = false; // T70: self-recovery retired (it counted the driver's own replugs and then refused starts)
        handoffAt = SystemClock.elapsedRealtime();
        CommunityStats window=CommunityVehicle.current();
        if (window!=null && window.start(android.os.SystemClock.elapsedRealtime()))
            DiagRecorder.markIncident("RECONNECT_LOOP","Three USB session attempts within 90 seconds");

        if (!recoverySession) {
            // Self-recovery switch off: exactly the tested hand-off (no reconnect gate, no watchdog).
            handler.removeCallbacks(sessionWatch);
            phase = GRANTED;
            log("Handing off to AaSessionService... (self-recovery off)");
            Intent plain = new Intent(this, AaSessionService.class);
            plain.setAction("aa.session.START");
            plain.putExtra(UsbManager.EXTRA_DEVICE, device);
            startService(plain);
            return;
        }
        long now = SystemClock.elapsedRealtime();
        int generation = reconnect.sessionStarted(now);
        if (generation < 0) {
            log("SESSION_START_REFUSED (" + reconnect.lastReason() + ")");
            if (reconnect.disabled()) {
                phase = FAILED;
            } else if (!reconnect.active()) {
                // Cooling down: wait, then let the normal poll find the phone again.
                phase = WAITING;
                targetPath = null;
                handler.removeCallbacks(pollRunnable);
                handler.postDelayed(pollRunnable, Math.max(0, reconnect.cooldownUntil() - now));
            }
            return;
        }
        phase = GRANTED;
        log("Handing off to AaSessionService... SESSION_START generation=" + generation);
        Intent sessionIntent = new Intent(this, AaSessionService.class);
        sessionIntent.setAction("aa.session.START");
        sessionIntent.putExtra(UsbManager.EXTRA_DEVICE, device);
        sessionIntent.putExtra("generation", generation);
        startService(sessionIntent);
        handler.removeCallbacks(sessionWatch);
        handler.postDelayed(sessionWatch, SESSION_WATCH_MS);
    }

    private static final long SESSION_WATCH_MS = 5000;
    private final Runnable sessionWatch = new Runnable() {
        @Override public void run() {
            reconcileSession("watchdog");
            if (reconnect.active()) handler.postDelayed(this, SESSION_WATCH_MS);
        }
    };

    /** Compares this helper's view with AaSessionService's same-process state and acts once. */
    private void reconcileSession(String trigger) {
        if (!recoverySession || !reconnect.active()) return;
        int generation = reconnect.generation();
        if (AaSessionService.liveGeneration == generation) return; // still running
        AaSessionService.End end = AaSessionService.lastEnd;
        long now = SystemClock.elapsedRealtime();
        boolean reported = end != null && end.generation == generation;
        if (!reported && !reconnect.startOverdue(now)) return; // START may not have been processed yet
        boolean clean = reported && end.clean;
        boolean operatorStop = reported && end.operatorStop;
        int decision = reconnect.sessionEnded(generation, clean, operatorStop, now);
        log("SESSION_ENDED generation=" + generation + " via " + trigger + " reported=" + reported
            + " clean=" + clean + " operatorStop=" + operatorStop + " -> " + reconnect.lastReason());
        handler.removeCallbacks(sessionWatch);
        if (decision == ReconnectPolicy.DISABLE) {
            phase = FAILED;
            log("RECONNECT_DISABLED; restart the helper to try again");
            return;
        }
        if (decision != ReconnectPolicy.REARM) return;
        // Back to waiting: a replugged phone goes through the normal detect/permission/AOAP path.
        phase = WAITING;
        targetPath = null;
        attempts = 0;
        aoapSwitchSent = false;
        removePermissionOverlay();
        handler.removeCallbacks(pollRunnable);
        handler.postDelayed(pollRunnable, ReconnectPolicy.COOLDOWN_MS);
        log("RECONNECT_ARMED, polling in " + ReconnectPolicy.COOLDOWN_MS + "ms");
    }

    /**
     * Why a Hackura launch must not reset the search now, or null when it may. Acts only once the
     * helper has stopped looking (GRANTED after a session, or FAILED); never during a hand-off, never
     * after an unclean end (workers/native objects may still be held), never past a reconnect latch.
     */
    private String launchRefusal(long now) {
        if (AaSessionService.sessionActiveNow()) return "AA session already active";
        if (phase != GRANTED && phase != FAILED) return "still connecting (waiting for the USB permission; accept the popup, or unplug and replug)";
        if (handoffAt >= 0 && handoffAt > AaSessionService.lastEndAt && now - handoffAt < ReconnectPolicy.START_GRACE_MS)
            return "hand-off in progress";
        AaSessionService.End end = AaSessionService.lastEnd;
        if (end != null && !end.clean) return "the last session did not close cleanly; unplug and replug";
        if (reconnect.disabled()) return "self-recovery stopped (" + reconnect.lastReason() + "); unplug and replug";
        if (reconnect.active()) return "a session is still being tracked";
        return null;
    }

    /** Short on-screen note for the Hackura icon (it has no screen of its own). */
    private void tell(String text) {
        try { android.widget.Toast.makeText(getApplicationContext(), text, android.widget.Toast.LENGTH_LONG).show(); }
        catch (RuntimeException e) { log("TOAST_FAILED " + e.getClass().getSimpleName()); }
    }

    private void tryForceStopHonda() {
        String pkg = "com.honda.androidauto.projection.sink";
        log("Attempting am force-stop " + pkg + "...");
        try {
            Process p = Runtime.getRuntime().exec(new String[]{
                "am", "force-stop", pkg});
            int rc = p.waitFor();
            if (rc == 0) {
                forceStopSucceeded = true;
                log("force-stop Honda: SUCCESS from app (rc=0)");
                return;
            }
            log("force-stop Honda: rc=" + rc + " (app likely lacks FORCE_STOP_PACKAGES)");
        } catch (Exception e) {
            log("force-stop Honda: EXCEPTION " + e.getMessage());
        }
        // Fallback: check if Honda was already stopped (user ran force-stop from ADB shell)
        try {
            ApplicationInfo info = getPackageManager().getApplicationInfo(pkg, 0);
            boolean stopped = (info.flags & ApplicationInfo.FLAG_STOPPED) != 0;
            forceStopSucceeded = stopped;
            log("Honda FLAG_STOPPED=" + stopped
                + (stopped ? " (Path A: user force-stopped from ADB)" : " (Path B: Honda active)"));
        } catch (PackageManager.NameNotFoundException e) {
            forceStopSucceeded = true;
            log("Honda package not found — no race possible (Path A)");
        }
    }

    static boolean isNonAoapPhone(UsbDevice device) {
        return device.getVendorId() == 0x22d9;
    }

    /** T80 wireless AA dongle ("smartBox") before its AOAP switch; acted on only if its serial was added. */
    static boolean isKnownDongle(UsbDevice device) {
        return device.getVendorId() == 0x2717 && device.getProductId() == 0xff40;
    }

    /**
     * Devices we switch into AOAP: the configured phone's vendor, or any device whose serial the operator
     * added with Add-Phone (e.g. a wireless AA dongle, which is not a OnePlus).
     */
    private boolean switchCandidate(UsbDevice device) {
        if (setupMode(this)) return false;
        if (isNonAoapPhone(device)) return true;
        // T340: any brand, by serial: the main phone or an added device (before, only the main phone's maker was switched).
        try {
            return phonePolicy.isCooperative() && phonePolicy.allows(device.getSerialNumber())
                && HondaPhonePolicy.recordable(device.getVendorId(), device.getProductId(), device.getDeviceClass(), device.getSerialNumber());
        } catch (RuntimeException e) { return false; }
    }

    private boolean policyAllows(UsbDevice device) {
        if (setupMode(this)) { rememberDevice(device); return false; } // T340: list only
        if (!phonePolicy.isCooperative()) return true;
        boolean allowed;
        try { allowed = phonePolicy.allows(device.getSerialNumber()) && !mainDisabled(this, device.getSerialNumber()); }
        catch (RuntimeException e) { allowed = false; }
        if (!allowed) logUnlisted(device);
        rememberDevice(device);
        return allowed;
    }

    /** Once per serial: the identity Add-Phone needs (e.g. a wireless AA dongle). Local log only. */
    private String lastUnlistedSerial;
    private void logUnlisted(UsbDevice device) {
        try {
            String s = device.getSerialNumber();
            if (s != null && s.equals(lastUnlistedSerial)) return;
            lastUnlistedSerial = s;
            log("POLICY_UNLISTED_DEVICE serial=" + s + " vid=" + Integer.toHexString(device.getVendorId())
                + " pid=" + Integer.toHexString(device.getProductId()) + " maker=" + device.getManufacturerName() + " product=" + device.getProductName());
        } catch (RuntimeException e) { log("POLICY_UNLISTED_DEVICE (identity unreadable) " + e.getClass().getSimpleName()); }
    }

    /** T110: every device seen before its accessory switch (real name), for the on/off list in Settings. */
    /** Serials already saved by this helper; T340 setup mode polls every 500 ms, so each is written once. */
    private final java.util.HashSet<String> remembered = new java.util.HashSet<String>();
    private void rememberDevice(UsbDevice device) {
        try {
            if (device == null) return;
            // T340 (CODEX-T340 F1): resolve the identity from the framework's own device list, never from the passed-in
            // object, so another app cannot inject a fabricated device through the exported attach activity. A device
            // not currently reported as connected is ignored.
            UsbDevice live = usbManager.getDeviceList().get(device.getDeviceName());
            if (live == null) return;
            if (UsbBulkTransport.isAllowedPhone(live)) return; // the accessory identity has no useful name
            String s = live.getSerialNumber();
            // T340: never the car's own root hubs or other hubs (they show up in the device list on this head unit).
            if (!HondaPhonePolicy.recordable(live.getVendorId(), live.getProductId(), live.getDeviceClass(), s)
                    || HondaPhonePolicy.isSystemDevice(live.getProductName(), live.getVendorId()) // T393: never the car's own Gen2TCU telematics unit
                    || remembered.contains(s)) return;
            SharedPreferences p = getSharedPreferences("honda_phone_policy", MODE_PRIVATE);
            if (p.edit().putString("recentDevices", HondaPhonePolicy.withRecent(p.getString("recentDevices", ""), s, live.getProductName())).commit()) {
                remembered.add(s);
                log("T340_DEVICE_LISTED vid=" + Integer.toHexString(live.getVendorId()) + " pid=" + Integer.toHexString(live.getProductId()));
            }
        } catch (RuntimeException e) { log("REMEMBER_DEVICE_FAILED " + e.getClass().getSimpleName()); }
    }
    /** T340 (CODEX-T340 F2): is this serial a device the framework currently reports as connected? */
    private boolean isConnectedSerial(String serial) {
        if (serial == null) return false;
        try {
            for (UsbDevice d : usbManager.getDeviceList().values()) {
                try { if (serial.equals(d.getSerialNumber())) return true; } catch (RuntimeException ignored) { }
            }
        } catch (RuntimeException ignored) { }
        return false;
    }

    private boolean rawPolicyAllows(UsbDevice device) {
        if (setupMode(this)) return false;
        try {
            return phonePolicy.allowsRaw(forceStopSucceeded,
                phonePolicy.isCooperative() ? device.getSerialNumber() : null) && !mainDisabled(this, device.getSerialNumber());
        } catch (RuntimeException e) { return false; }
    }

    private boolean switchToAoap(UsbDevice device) {
        if (!rawPolicyAllows(device)) { log("POLICY_REJECTED: AOAP switch identity"); return false; }
        log("AOAP mode switch: opening " + device.getDeviceName()
            + " vid=" + Integer.toHexString(device.getVendorId())
            + " pid=" + Integer.toHexString(device.getProductId()));
        UsbDeviceConnection conn = usbManager.openDevice(device);
        if (conn == null) {
            log("AOAP switch: openDevice failed");
            return false;
        }
        try {
            byte[] buf = new byte[2];
            int r = conn.controlTransfer(0xC0, 51, 0, 0, buf, 2, 10000);
            if (r != 2) {
                log("AOAP switch: GET_PROTOCOL failed r=" + r);
                return false;
            }
            int ver = (buf[0] & 0xFF) + ((buf[1] & 0xFF) << 8);
            log("AOAP switch: protocol version=" + ver);
            if (ver < 1) {
                log("AOAP switch: device does not support AOAP (version " + ver + ")");
                return false;
            }
            String[] strings = {"Android", "Android Auto", "Android Auto",
                                "1.0", "http://www.android.com/auto", "0000000012345678"};
            String[] labels = {"manufacturer", "model", "description",
                               "version", "URI", "serial"};
            for (int i = 0; i < strings.length; i++) {
                byte[] strBytes = strings[i].getBytes("UTF-8");
                r = conn.controlTransfer(0x40, 52, 0, i, strBytes, strBytes.length, 10000);
                log("AOAP SEND_STRING[" + i + " " + labels[i] + "]=\""
                    + strings[i] + "\" r=" + r + " expected=" + strBytes.length);
                if (r != strBytes.length) {
                    log("AOAP switch: SEND_STRING incomplete at index " + i
                        + " (got " + r + ", expected " + strBytes.length + ")");
                    return false;
                }
            }
            r = conn.controlTransfer(0x40, 53, 0, 0, null, 0, 10000);
            log("AOAP START_ACCESSORY r=" + r);
            if (r < 0) {
                log("AOAP switch: START_ACCESSORY failed");
                return false;
            }
            log("AOAP switch complete — phone will re-enumerate as vid=18d1 pid=2d00/2d01");
            return true;
        } catch (Exception e) {
            log("AOAP switch: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            return false;
        } finally {
            conn.close();
        }
    }

    /**
     * Try Honda's VBUS reset via their local socket. Causes USB power cycle
     * → phone re-enumerates → clean AOAP session possible.
     * May fail if socket permissions restrict third-party apps.
     */
    private boolean tryVbusReset(String command) {
        log("Attempting VBUS reset via GAL socket: " + command);
        LocalSocket socket = new LocalSocket();
        try {
            LocalSocketAddress addr = new LocalSocketAddress(
                "/data/misc/gal/socket", LocalSocketAddress.Namespace.FILESYSTEM);
            socket.connect(addr);
            socket.setSoTimeout(1500); // T393: bound the read so a GAL socket that never replies can't hang the UI thread (ANR)
            socket.setReceiveBufferSize(256);
            socket.setSendBufferSize(256);
            byte[] cmdBytes = command.getBytes();
            socket.getOutputStream().write(cmdBytes.length);
            socket.getOutputStream().write(cmdBytes);
            byte[] buf = new byte[256];
            int n = socket.getInputStream().read(buf);
            if (n > 0) {
                String response = new String(buf, 0, n > 0 && buf[n-1] == 0 ? n - 1 : n);
                log("VBUS reset response: '" + response + "'");
                return "OK".equalsIgnoreCase(response.trim());
            }
            log("VBUS reset: no response");
            return false;
        } catch (IOException e) {
            log("VBUS reset failed (socket access denied?): " + e.getMessage());
            return false;
        } finally {
            try { socket.close(); } catch (IOException ignored) {}
        }
    }

    private void log(String msg) {
        long mono = SystemClock.elapsedRealtime();
        Log.i(TAG, mono + " " + msg);
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        removePermissionOverlay();
        if (receiverRegistered) {
            try { unregisterReceiver(resultReceiver); } catch (Exception ignored) { }
        }
        if (detachReceiverRegistered) {
            try { unregisterReceiver(usbEventReceiver); } catch (Exception ignored) { }
        }
        if (sessionEndReceiverRegistered) {
            try { unregisterReceiver(sessionEndReceiver); } catch (Exception ignored) { }
        }
        log("=== Service stopped ===");
        super.onDestroy();
    }
}
