package com.ysk.hackuracast;

/** Setup choices are guidance only. A phone address cannot identify the car or its network. */
enum ConnectionGuide {
    AUTO("Which setup do I use?",
        "Bluetooth can start Standby. Apps, vehicle updates and diagnostics also need a local network. If the receiver works, leave your hotspot as it is."),
    BUILT_IN("Built-in wireless Android Auto",
        "Hotspot OFF. Turn on phone Wi-Fi and Bluetooth. Pair HandsFreeLink and enable Wireless Android Auto in Hackura on the car. Wait for Wi-Fi Direct, then scan. The usual receiver is 192.168.49.1."),
    DONGLE("AAWireless or USB dongle",
        "The dongle handles Android Auto. For Hackura, use a shared network or turn on your phone hotspot with Wi-Fi sharing if supported. Join it from the car’s Wi-Fi settings. If the dongle disconnects, try wired AA for setup."),
    USB("Wired Android Auto",
        "The USB cable carries Android Auto. For Hackura, join both devices to the same Wi-Fi or turn on the phone hotspot and join it from the car’s Wi-Fi settings. Skip the AT&T hotspot menu."),
    LAN("Shared Wi-Fi",
        "Hotspot optional. Join the car and phone to the same Wi-Fi. Guest networks may block device-to-device traffic. Check the car’s IP in Cockpit Menu → System → Connectivity if discovery fails."),
    BT("Bluetooth only",
        "No hotspot needed for calls or Bluetooth audio. Linking HandsFreeLink can trigger Standby, but Bluetooth alone cannot carry Hackura apps, updates or diagnostics. Check for Wi-Fi Direct or shared Wi-Fi."),
    HOTSPOT("Phone hotspot",
        "Turn on Mobile Hotspot on your phone. In the car’s Wi-Fi settings, join the phone’s network, not the AT&T hotspot. Check that the car appears among connected devices on your phone, then scan.");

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
            case HOTSPOT: return "Check that the car appears in the phone’s hotspot device list.";
            case DONGLE: return "Check Wi-Fi sharing. The dongle’s own network may only carry Android Auto.";
            case USB: return "USB alone carries Android Auto. Connect the car and phone to a common network.";
            case LAN: return "Check for guest isolation and compare the saved IP with the car’s Connectivity screen.";
            case BT: return "Bluetooth alone can’t reach the receiver. Choose a Wi-Fi setup above.";
            default: return "Choose your setup above for steps, then retry.";
        }
    }
}
