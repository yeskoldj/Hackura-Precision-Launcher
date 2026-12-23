# Hackura Tester Kit (T400) — Linux Support

This package preserves the official **Hackura Tester Kit (T400)** from [bustinjon/RDX-ReverseEngineering-public](https://github.com/bustinjon/RDX-ReverseEngineering-public) (Windows `Hackura-Installer.cmd` and all app source files are untouched) and adds native **Linux x86_64** support via `./hackura.sh`.

> **First time?** Follow the developer's instructions in [README.md](README.md) and [USING-THE-INSTALLER.md](USING-THE-INSTALLER.md) — do your first run with the developer on a call/chat and verify **Compatibility** before installing.

---

## Requirements
- Linux x86_64 with standard utilities (`bash`, `curl`, `tar`, `unzip`, `sha256sum`, `sha1sum`).
- **No manual toolchain install required:** `./hackura.sh setup` detects any existing `pwsh`, JDK 17 (`JAVA_HOME`), or Android SDK (`ANDROID_HOME` / `~/Android/Sdk`), and offers to download and checksum-verify official Linux copies of anything missing into `./prereqs/` (nothing is installed system-wide):
  - PowerShell 7.7.1 (SHA-256 verified)
  - Eclipse Temurin JDK 17.0.21.1+2 (SHA-256 verified)
  - Android Command-Line Tools (SHA-1 verified) + `platform-tools` (`adb`), `platforms;android-33`, and `build-tools;32.0.0`

---

## Quick Start (Linux)

### 1. Unzip and prepare the toolchain (on Wi-Fi)
```bash
unzip HackuraTesterKit-T400-Linux.zip -d HackuraKit
cd HackuraKit
chmod +x hackura.sh
./hackura.sh setup
```
This downloads and verifies the Linux build tools once into `./prereqs/`.

### 2. Put the car in ADB mode
Car parked, engine/accessory on, **phone unplugged**:
1. Press and **HOLD** **Back + Home + Sideview** (side-panel button).
2. Select the **bottom option** in the diagnostic menu.
3. **HOLD** the three buttons again.
4. Select **USB Mode** (top-left) and switch **CARPLAY** to **ADB**.
5. Connect the laptop USB cable to the car's Android Auto / CarPlay USB data port.
6. Exit the diagnostic menu back to the car's Home screen. When **"Allow USB debugging?"** appears on the car screen, check **"Always allow from this computer"** and tap **OK**.

> Before installing, disable Honda's built-in Android Auto for your phone on the car (`Settings > Connections > Android Auto > your phone > Disable`).

### 3. Run (automatic guarded mode or step-by-step)

**Option A — Automatic guarded flow (recommended):**
```bash
./hackura.sh auto
```
Runs **Step 1 (Check car) → Step 2 (Compatibility MATCH) → Step 3 (Build from car) → Step 4 (Install)** in order. If any step fails—or if Compatibility does not report a full `MATCH`—it **exits immediately** with a non-zero exit code without touching the car. Step 4 still asks for your final confirmation before installing.

**Option B — Step-by-step or interactive menu:**
Run `./hackura.sh` with no arguments for the persistent interactive menu (stays open until `0) Exit`), or run each step individually:

```bash
./hackura.sh check      # 1. Confirm ADB connection to the head unit (read-only)
./hackura.sh compat     # 2. Check compatibility — STOP and send report if not MATCH (read-only)
./hackura.sh build      # 3. Pull car material (read-only) and build your local APK
./hackura.sh install    # 4. Install Hackura and configure permissions/accessibility
```

### 4. Finish on the car
1. Unplug the laptop and **switch `USB Mode` back from `ADB` to `CARPLAY`** (this single switch re-enables both CarPlay and Android Auto over USB).
2. Swipe left-to-right on the car Home screen to **All apps**, find **Hackura**, and add it to the home screen.
3. **Power the car off, then back on.**
4. When Honda shows its **"Non authorized"** warning, tap **Dismiss** (**never** tap *"Remove all"*).
5. Plug your phone in via USB; in Hackura, hold the side-panel button → **Phone & devices** → **Make main phone**.

---

## All Commands

```bash
./hackura.sh                               # Interactive menu (stays open until Exit)
./hackura.sh auto [opts]                   # Guarded pipeline: 1.Check -> 2.Compat -> 3.Build -> 4.Install (exits on any failure)
./hackura.sh setup                         # Check/download verified Linux prerequisites into ./prereqs/
./hackura.sh check                         # Check car connection and current state
./hackura.sh compat                        # Run read-only compatibility check (saves installer/reports/)
./hackura.sh build                         # Pull from car and build local APK
./hackura.sh install [opts]                # Install or update staged APK on the car
./hackura.sh uninstall [opts]              # Remove Hackura and restore Wi-Fi/accessibility settings
./hackura.sh uninstall -SaveLogs           # Copy car logs before uninstalling
./hackura.sh uninstall -ReturnToStock      # Uninstall and clear Honda's "Non authorized" warning history
./hackura.sh logs                          # Copy Hackura car logs to installer/car-logs/
./hackura.sh devices                       # List phones seen by the car
./hackura.sh rename <SERIAL> "<Name>"      # Rename a device on the car
```

> **Before uninstalling:** turn **Wireless Android Auto OFF** in Hackura settings on the car first so it can restore the car's Wi-Fi cleanly.

---

## Linux Troubleshooting

- **`adb` reports `no permissions` (or `Car not found` with USB plugged in):**
  Your Linux user needs udev permissions for USB ADB devices. Install your distro's Android udev rules and reload:
  - Arch / derivatives: `sudo pacman -S android-udev && sudo udevadm control --reload-rules`
  - Debian / Ubuntu: `sudo apt install android-sdk-platform-tools-common && sudo udevadm control --reload-rules`
  - Fedora: `sudo dnf install android-tools && sudo udevadm control --reload-rules`
  - Quick one-time alternative (any distro): `sudo ./prereqs/android-sdk/platform-tools/adb start-server` before running `./hackura.sh`.
- **`A device is connected but shows as unauthorized`:**
  Exit the car's diagnostic menu back to the Home screen (the **"Allow USB debugging?"** prompt often appears behind it). If it does not appear, unplug and replug the USB cable while on the car's Home screen, then tap **OK**.
- **Keep private:** `work/`, `owner-key/`, and `installer/app/` hold your car's credentials and your local signing key. Never share them.

---

## What Changed From the Windows Kit
Only minimal cross-platform changes were added so the same kit works on both Windows and Linux:
- `hackura.sh`: Linux CLI launcher, persistent interactive menu, guarded `auto` flow, and checksum-verified prerequisite bootstrapper.
- `README-LINUX.md`: Linux setup, usage, and troubleshooting documentation.
- `installer/Hackura-Installer.ps1`, `builder/Hackura-Builder.ps1`, `builder/Build-RdxUsbHelper.ps1`: conditional `.exe` suffix on Unix, forward-slash path normalization, `ProcessStartInfo.ArgumentList` on Unix, `[IO.Path]::PathSeparator`, Linux `Find-Jdk17`/`Find-AndroidSdk` paths, and `pwsh` fallback.
- `app-source/`, `Hackura-Installer.cmd`, `installer/build-config.json`, `installer/compat-profiles.json`, `README.md`, `USING-THE-INSTALLER.md`, and `settings-guide/` are **100% unmodified**.

---

## Credits
- **Hackura & RDX Reverse Engineering:** [bustinjon/RDX-ReverseEngineering-public](https://github.com/bustinjon/RDX-ReverseEngineering-public)
- **Linux port, CLI wrapper & documentation:** Yeremi Rosa (@yeskoldj)
