package com.ysk.hackuracast;

/** Setup choices are guidance only. A phone address cannot identify the car or its network. */
enum ConnectionGuide {
    AUTO("Which setup do I use?",
        "Bluetooth can start Standby. Apps, vehicle updates and diagnostics also need a local network. If the receiver works, leave your hotspot as it is."),
    BUILT_IN("Built-in Wireless Android Auto",
        "Hotspot OFF. Turn on phone Wi-Fi and Bluetooth. Pair HandsFreeLink and enable Wireless Android Auto in Hackura on the car. Wait for Wi-Fi Direct, then scan. The usual receiver is 192.168.49.1."),
    DONGLE("Wireless adapter (dongle)",
        "Hotspot ON. The adapter only carries Android Auto. For Hackura, turn on your phone hotspot and join it from the car’s Wi-Fi settings, not the AT&T hotspot. Your phone must support Wi-Fi and hotspot at the same time."),
    USB("USB cable",
        "Hotspot ON. The cable only carries Android Auto. For Hackura, turn on your phone hotspot and join it from the car’s Wi-Fi settings, not the AT&T hotspot.");

    final String label, steps;
    ConnectionGuide(String label, String steps) { this.label=label; this.steps=steps; }
    @Override public String toString() { return label; }

    String failure(boolean scanned, boolean local, boolean vpn) {
        String reason = scanned ? "No discovery reply. " : "Saved receiver did not respond. ";
        return reason + (local ? "Check the car’s network and IP. " : "No local Wi-Fi address detected on this phone. ")
            + (vpn ? "Check VPN local network access. " : "")
            + nextStep();
    }

    private String nextStep() {
        switch (this) {
            case BUILT_IN: return "Keep hotspot off. Wait for the car’s Wi-Fi Direct link, then retry.";
            case DONGLE: return "Check that the hotspot is on and the car appears in its device list. The adapter’s own network only carries Android Auto.";
            case USB: return "Check that the hotspot is on and the car appears in its device list. The cable only carries Android Auto.";
            default: return "Choose your setup above for steps, then retry.";
        }
    }
}
