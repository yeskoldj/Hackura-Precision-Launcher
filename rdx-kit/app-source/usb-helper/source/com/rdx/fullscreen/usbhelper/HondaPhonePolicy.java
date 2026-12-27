package com.rdx.fullscreen.usbhelper;

/**
 * Operator-selected phone policy. This does not read or prove Honda's preference.
 * T41: besides the configured phone, up to MAX_EXTRA extra phones may be allowed. Each needs the
 * same Honda per-phone Android Auto Disabled/Never setting, done by the operator.
 */
public final class HondaPhonePolicy {
    /** T240: transport-owner policy. No device identifiers are logged by callers. */
    static final class Wireless {
        static String owner(java.util.Map<String, String> links, String address, String main) {
            if (address == null) return null;
            String found = null;
            boolean ambiguous = false;
            boolean mainMatched = false;
            for (java.util.Map.Entry<String, String> e : links.entrySet()) {
                if (!address.equalsIgnoreCase(e.getValue())) continue;
                if (main != null && main.equals(e.getKey())) mainMatched = true;
                if (found != null && !found.equals(e.getKey())) ambiguous = true;
                found = e.getKey();
            }
            if (ambiguous) return mainMatched ? main : null;
            if (found != null) return found;
            // Preserve T230's first-pair bootstrap fallback, but bind it to the main phone now.
            return main != null && !links.containsKey(main) ? main : null;
        }
        static boolean allowed(String owner, String off) {
            if (owner == null || owner.length() == 0) return false;
            if (off != null) for (String s : off.split(",")) if (owner.equals(s)) return false;
            return true;
        }
        static boolean stop(boolean tcp, boolean active, String owner, String off) {
            return tcp && active && !allowed(owner, off);
        }
        /** Two different live bootstrap owners cannot safely identify a TCP arrival. */
        static String admissionOwner(String client, String held) {
            return client != null && held != null && !client.equals(held) ? null : client != null ? client : held;
        }
        /** Pure: bind serial -> address while stripping any stale serial that previously claimed the same BT MAC. */
        static java.util.LinkedHashMap<String, String> withUniqueLink(java.util.Map<String, String> existing, String serial, String address) {
            java.util.LinkedHashMap<String, String> out = new java.util.LinkedHashMap<String, String>();
            if (existing != null) {
                for (java.util.Map.Entry<String, String> e : existing.entrySet()) {
                    if (e.getKey().equals(serial)) continue;
                    if (address != null && address.equalsIgnoreCase(e.getValue())) continue;
                    out.put(e.getKey(), e.getValue());
                }
            }
            if (serial != null && address != null) out.put(serial, address);
            return out;
        }
        /** Pure: remove one serial from btLinks. */
        static java.util.LinkedHashMap<String, String> withoutSerial(java.util.Map<String, String> existing, String serial) {
            java.util.LinkedHashMap<String, String> out = new java.util.LinkedHashMap<String, String>();
            if (existing != null) {
                for (java.util.Map.Entry<String, String> e : existing.entrySet()) {
                    if (!e.getKey().equals(serial)) out.put(e.getKey(), e.getValue());
                }
            }
            return out;
        }
    }
    static final int MAX_EXTRA = 4;
    private final String serial;
    private final String[] extras;

    public HondaPhonePolicy(String serial) { this(serial, null); }

    public HondaPhonePolicy(String serial, String extraList) {
        if (serial != null && !isValidSerial(serial)) throw new IllegalArgumentException("Invalid phone serial");
        this.serial = serial;
        this.extras = serial == null ? new String[0] : parseExtras(extraList);
    }

    public static boolean isValidSerial(String value) {
        return value != null && value.matches("[A-Za-z0-9._-]{1,64}");
    }

    /** T90: re-configuring the same main phone keeps the Add-Phone list; a different or no main phone clears it. */
    public static boolean keepsExtras(String savedPhone, String newPhone) {
        return newPhone != null && newPhone.equals(savedPhone);
    }

    /** T100/T110: devices seen lately (allowed or not), newest first, "serial|name;serial|name" for the Settings list. */
    static final int RECENT_MAX = 8;
    public static String withRecent(String list, String serial, String name) {
        if (!isValidSerial(serial)) return list == null ? "" : list;
        String label = name == null ? "" : name.replaceAll("[|;\\r\\n]", " ").trim();
        StringBuilder out = new StringBuilder(serial).append('|').append(label);
        int kept = 1;
        for (String[] e : parseRecent(list)) {
            if (kept >= RECENT_MAX) break;
            if (e[0].equals(serial)) continue;
            out.append(';').append(e[0]).append('|').append(e[1]);
            kept++;
        }
        return out.toString();
    }

    /** T400: the recent-devices list with one serial removed (used to forget a device). Pure, host-tested. */
    public static String withoutRecent(String list, String serial) {
        StringBuilder out = new StringBuilder();
        for (String[] e : parseRecent(list)) {
            if (e[0].equals(serial)) continue;
            if (out.length() > 0) out.append(';');
            out.append(e[0]).append('|').append(e[1]);
        }
        return out.toString();
    }

    /** Entries as {serial, name}; malformed ones are dropped. */
    public static java.util.List<String[]> parseRecent(String list) {
        java.util.ArrayList<String[]> out = new java.util.ArrayList<String[]>();
        if (list == null || list.isEmpty()) return out;
        for (String part : list.split(";")) {
            int bar = part.indexOf('|');
            String serial = bar < 0 ? part : part.substring(0, bar);
            if (isValidSerial(serial)) out.add(new String[]{serial, bar < 0 ? "" : part.substring(bar + 1)});
        }
        return out;
    }

    /** Comma-separated list; invalid, duplicate or surplus entries are dropped. */
    static String[] parseExtras(String list) {
        if (list == null || list.isEmpty()) return new String[0];
        java.util.LinkedHashSet<String> kept = new java.util.LinkedHashSet<String>();
        for (String part : list.split(",")) {
            String s = part.trim();
            if (isValidSerial(s) && kept.size() < MAX_EXTRA) kept.add(s);
        }
        return kept.toArray(new String[kept.size()]);
    }

    /** List with one serial added (no duplicates, at most MAX_EXTRA). */
    static String withExtra(String list, String add) {
        String[] cur = parseExtras(list);
        java.util.LinkedHashSet<String> kept = new java.util.LinkedHashSet<String>(java.util.Arrays.asList(cur));
        if (isValidSerial(add) && kept.size() < MAX_EXTRA) kept.add(add);
        return join(kept);
    }

    static String withoutExtra(String list, String remove) {
        java.util.LinkedHashSet<String> kept = new java.util.LinkedHashSet<String>(java.util.Arrays.asList(parseExtras(list)));
        kept.remove(remove);
        return join(kept);
    }

    private static String join(java.util.Collection<String> items) {
        StringBuilder b = new StringBuilder();
        for (String s : items) { if (b.length() > 0) b.append(','); b.append(s); }
        return b.toString();
    }

    /**
     * T340: with no main phone (and not the old explicit any-phone mode), Hackura is in setup mode. It takes no phone,
     * leaves Honda alone and only lists plugged-in devices, so the owner picks the main phone in Settings.
     */
    static final String LEGACY_ANY_PHONE = "legacyAnyPhone";
    static boolean setupMode(String main, boolean legacyAnyPhone) { return main == null && !legacyAnyPhone; }

    /**
     * T340: a device worth listing in Settings or switching by serial: a real serial, not the car's own USB root hubs
     * (Linux Foundation 0x1d6b, seen on this head unit), not a hub, not a phone already in accessory (AOAP) mode.
     */
    static boolean recordable(int vendorId, int productId, int deviceClass, String serial) {
        if (!isValidSerial(serial) || vendorId == 0x1d6b || deviceClass == 9) return false;
        return !(vendorId == 0x18d1 && productId >= 0x2d00 && productId <= 0x2d05);
    }

    /**
     * T393: the head unit's OWN telematics unit ("Gen2TCU") is NOT a phone and must never be listed or chosen as a main
     * phone. Matched by product name only (TCU / GEN2). We deliberately do NOT filter "Auto_Link" - that is a user's
     * wireless-AA dongle (an aftermarket adapter the owner chooses to use), not a car-internal device - and we do NOT
     * filter by vendor id, because the id observed for these devices is ambiguous and could belong to such a dongle.
     * Note: the AOAP-switch hang that picking a non-phone used to cause is already prevented by the VBUS-reset socket
     * timeout (UsbHelperService.tryVbusReset), so this filter is only list hygiene, not the safety net.
     */
    static boolean isSystemDevice(String productName, int vendorId) {
        if (productName == null) return false;
        String n = productName.trim().toUpperCase(java.util.Locale.US);
        return n.contains("TCU") || n.contains("GEN2");
    }
    /** Name-only form for the Settings list, where only the saved product name is available. */
    static boolean isSystemDevice(String productName) { return isSystemDevice(productName, 0); }

    /** T340: the main phone may be chosen on the car only while none is set, from a listed device. */
    static boolean canChooseMain(String main, boolean legacyAnyPhone, String candidate) {
        return setupMode(main, legacyAnyPhone) && isValidSerial(candidate);
    }

    /** T340: owner-chosen device names, "serial|name;..." in prefs key DEVICE_NAMES (renamed from the laptop installer). */
    static final String DEVICE_NAMES = "deviceNames";
    static final int NAME_MAX = 30, NAMES_MAX = 16;
    /** Letters, digits, space and . _ - ( ) only: the name travels through the car's shell from the installer. */
    static String cleanName(String name) {
        if (name == null) return "";
        String n = name.trim();
        if (n.length() > NAME_MAX || !n.matches("[A-Za-z0-9 ._()-]*")) return null;
        return n;
    }
    /** List with the name set (empty name removes it); null when the serial or name is not acceptable. */
    static String withName(String list, String serial, String name) {
        String n = cleanName(name);
        if (!isValidSerial(serial) || n == null) return null;
        StringBuilder out = new StringBuilder();
        if (!n.isEmpty()) out.append(serial).append('|').append(n);
        int kept = n.isEmpty() ? 0 : 1;
        for (String[] e : parseRecent(list)) {
            if (e[0].equals(serial) || e[1].isEmpty() || kept >= NAMES_MAX) continue;
            if (out.length() > 0) out.append(';');
            out.append(e[0]).append('|').append(e[1]);
            kept++;
        }
        return out.toString();
    }
    static String nameFor(String list, String serial) {
        for (String[] e : parseRecent(list)) if (e[0].equals(serial) && !e[1].isEmpty()) return e[1];
        return null;
    }
    /** Shown name: the owner's name, else the phone's own product name, else Main phone / Device. */
    static String displayName(String custom, String product, boolean isMain) {
        if (custom != null && !custom.trim().isEmpty()) return custom.trim();
        if (product != null && !product.trim().isEmpty()) return product.trim();
        return isMain ? "Main phone" : "Device";
    }

    public boolean isCooperative() { return serial != null; }

    public boolean allows(String candidate) {
        if (serial == null || serial.equals(candidate)) return true;
        for (String e : extras) if (e.equals(candidate)) return true;
        return false;
    }

    /** An Add-Phone serial (not the configured phone). */
    public boolean isExtra(String candidate) {
        if (candidate == null) return false;
        for (String e : extras) if (e.equals(candidate)) return true;
        return false;
    }

    public boolean allowsRaw(boolean legacyStopped, String candidate) {
        return isCooperative() ? allows(candidate) : legacyStopped;
    }

    int extraCount() { return extras.length; }
}
