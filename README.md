<div align="center">

# Hackura Precision Launcher

**A cockpit launcher for the car and a no-root Android companion app**
for **Acura RDX (2019–2021)** & **Acura TLX (2021–2023)**

Built on top of **[Hackura T400 by bustinjon](https://github.com/bustinjon/RDX-ReverseEngineering-public)**

[![Latest Release](https://img.shields.io/github/v/release/yeskoldj/Hackura-Precision-Launcher?style=flat-square&color=E11D48)](https://github.com/yeskoldj/Hackura-Precision-Launcher/releases/latest)
[![CI](https://img.shields.io/github/actions/workflow/status/yeskoldj/Hackura-Precision-Launcher/ci.yml?branch=main&style=flat-square&label=CI)](https://github.com/yeskoldj/Hackura-Precision-Launcher/actions/workflows/ci.yml)
[![Vehicles](https://img.shields.io/badge/Vehicles-Acura%20RDX%2019--21%20%C2%B7%20TLX%2021--23-0EA5E9?style=flat-square)](#1-supported-vehicles--requirements)
[![Android](https://img.shields.io/badge/Phone-Android%2010%2B%20%C2%B7%20No%20Root-16A34A?style=flat-square)](#1-supported-vehicles--requirements)
[![CLI](https://img.shields.io/badge/Installer-Linux%20%26%20Windows%20PowerShell-6366F1?style=flat-square)](#3-installation--linux--windows-powershell-cli)
[![License: MIT](https://img.shields.io/badge/License-MIT-F59E0B?style=flat-square)](LICENSE)

[**Download Latest Release**](https://github.com/yeskoldj/Hackura-Precision-Launcher/releases/latest) · [**Setup Order**](#2-exact-setup-order-choose-your-path) · [**Connection Guide (Wireless / Dongle / Wired USB)**](#5-connection-guide-wireless-aa-dongle-or-wired-usb--hotspot) · [**Troubleshooting**](#10-troubleshooting) · [**Changelog**](CHANGELOG.md) · [**Report a Bug**](https://github.com/yeskoldj/Hackura-Precision-Launcher/issues/new/choose)

<br>

![Hackura Precision Launcher 1920x720 Cockpit Preview](docs/media/precision-launcher-hero.png)

*The launcher on the 1920×720 display: Racing Red theme, Sport clock, now playing from Android Auto.*

</div>

---

> **Upstream Credit:** Core Hackura (full-screen Android Auto & Acura RDX/TLX reverse engineering) is created and maintained by **[bustinjon](https://github.com/bustinjon/RDX-ReverseEngineering-public)** ([Ko-fi](https://ko-fi.com/bustinjon)). If you only want full-screen Android Auto without the Precision Launcher or streaming companion, use the upstream Hackura kit directly. Everything here is made possible thanks to `bustinjon`'s work! See [`NOTICE.md`](NOTICE.md).

> **SAFETY & OPERATOR RESPONSIBILITY DISCLAIMER:**
> This open-source software is designed for **parked use and passenger entertainment only**. Never watch video or interact with distracting screens while driving, and always obey all local, state, and national traffic laws. By installing, accepting the in-app notice, or using this software, the **vehicle owner and operator assume 100% sole responsibility** for vehicle operation and for how this software is used in the vehicle — **including by any family member, friend, guest, or other driver**. This software is provided **"AS IS"** without warranty of any kind; the developers assume zero liability for any accident, injury, citation, or damage.

---

## What It Does

- **Launcher for the car screen:** apps, clock, music and your name, with 5 themes, 7 clocks, adjustable **Text size** (`Standard` / `Large` / `Extra Large`) for far-dash readability, and your own wallpaper.
- **Video and web apps on the car display:** YouTube, Plex, Spotify, Netflix, Crunchyroll and any website, while the phone stays free.
- **Hands-free:** the phone connects by itself when the car starts.
- **Split screen with Android Auto:** watch video in one of Android Auto's two cards while maps and navigation stay visible beside it — works with Coolwalk, Android Auto 18.3+ (Cielo edge-to-edge), Dark & Light Mode, with touchpad control on both sides.
- **Optional Trackpad pointer mode & precision edge scroll:** keep the default 1:1 `Direct` touchpad or switch to relative laptop-style `Trackpad` mode in *Cockpit Menu → Touchpad*, paired with an overhauled right-edge scroll strip.
- **OEM Speedometer MID Gauges (no root, no extra hardware):** turn the Acura gauge cluster's `Navigation` tab into a live full-color `120×120` **Digital Speedometer**, **Sport Arc (Type S)**, **0–60 Timer**, or **Speed + Clock** with configurable top info (`Auto` rotating every 6 s, `Time`, `Max Speed`, `Altitude`, `Compass`) and automatic Google Maps / Waze yield. *(Upcoming OBD-II Bluetooth / ECU telemetry expansion: see [Cluster Telemetry Roadmap](docs/CLUSTER-TELEMETRY-ROADMAP.md)).*
- **Car App Now Playing on Gauge Cluster & Launcher:** what is playing in YouTube, Spotify, Plex, or Netflix appears on the Launcher's Now Playing card and forwards to the Acura speedometer MID / HUD.
- **One button for everything:** the side-panel button cycles Android Auto, your open app, split screen and the launcher.
- **Welcome animation** with your car (RDX or TLX, Type S style) and your name each time you start it.
- **Updates from the phone app,** with every version's changes, everything the app can do, and a notice when your vehicle needs an update.

### Cockpit Menu
![Cockpit Menu on the car display](docs/media/cockpit-menu.png)

### Hackura Launcher for Android (no root)
![Hackura Launcher Android app](docs/media/phone-app-preview.png)

---

## Table of Contents
1. [Supported Vehicles & Requirements](#1-supported-vehicles--requirements)
2. [Exact Setup Order (Choose Your Path)](#2-exact-setup-order-choose-your-path)
3. [Installation — Linux & Windows PowerShell (CLI)](#3-installation--linux--windows-powershell-cli)
4. [Updating Later (Vehicle & Phone)](#4-updating-later-vehicle--phone)
5. [Connection Guide: Wireless AA, Dongle, or Wired USB + Hotspot](#5-connection-guide-wireless-aa-dongle-or-wired-usb--hotspot)
6. [First-Time Setup & App Accounts (Phone Sign-In)](#6-first-time-setup--app-accounts-phone-sign-in)
7. [Using Precision Launcher, 1-Tap Voice Search & Multi-App Warm Standby](#7-using-precision-launcher-1-tap-voice-search--multi-app-warm-standby)
8. [Cockpit Customization (Themes, Wallpapers, 7 Clocks, 6 Animations, 4 Widgets)](#8-cockpit-customization-themes-wallpapers-7-clocks-6-animations-4-widgets)
9. [Using Mode 2 (Landscape Screen Mirror Fallback)](#9-using-mode-2-landscape-screen-mirror-fallback)
10. [Troubleshooting](#10-troubleshooting)
11. [Credits, License & Verification](#11-credits-license--verification)

---

## 1. Supported Vehicles & Requirements

### Supported Vehicles
- **Acura RDX (2019–2021)**
- **Acura TLX (2021–2023)**
- Must pass the built-in Hackura compatibility check (`Compat`) before installing.

### Android Phone Requirements (No Root Required)
- **Android Version:** **Android 10 (API 29)** or newer. **Android 12+ (API 31+)** is recommended for hands-free Bluetooth `CompanionDeviceManager` auto-connect.
- **Root:** **NOT required** (works on stock, locked-bootloader phones including Samsung Galaxy Z Fold / S series, Google Pixel, OnePlus, Motorola, Xiaomi, etc.).
- **Do I need to install Chromium separately?** **NO.** Mode 1 automatically uses your Android phone's built-in **Android System WebView / Google Chrome** engine. Simply make sure **Android System WebView** and **Google Chrome** are up to date in the Google Play Store (Chromium 110+ recommended).
- **Phone App (`Hackura Launcher`):** Installed automatically onto your phone by our script (`phone` or `auto` command), or manually from GitHub Releases (`HackuraLauncher.apk`).
- **Hardware:** Standard hardware H.264 (`video/avc`) encoder, Wi-Fi, and Bluetooth.
- **Recommended Phone Setting (One-Time):** Set **Settings → Apps → Hackura Launcher → Battery → Unrestricted** so Android never throttles Standby or your warm web apps in the background.

### PC / Laptop Requirements (What the Script Installs Automatically)
- **Linux (`./install-hackura-launcher.sh`):** Only requires standard `bash`, `curl`, `tar`, `unzip`, and USB access. The script **automatically downloads and SHA-256 verifies** PowerShell 7, JDK 17, and the Android SDK (`adb`, `android-33`, `build-tools 32.0.0`) locally inside `rdx-kit/prereqs/` — nothing is installed system-wide.
- **Windows (`.\install-hackura-launcher.ps1`):** Uses **Windows PowerShell 5.1** (already built into Windows 10/11) or **PowerShell 7+**, bundled `adb.exe`, and **automatically downloads & verifies** JDK 17 + Android SDK when building from your vehicle.
- **Cable:** A good USB **data** cable (not charge-only) connecting your laptop to the vehicle's **center-console Android Auto / CarPlay USB port**.

### How to Enable ADB Mode on Acura RDX / TLX
1. Start the car in **Park**, unplug your phone, and wait for the head unit to finish booting.
2. Open Acura **Settings → System → About** and tap **Build Number** 7 times to enable Developer Options (if not already enabled).
3. Open **Settings → System → Developer Options** → enable **USB Debugging**, and switch **USB Mode** (or Diagnostic / Smartphone Connection USB Role) to **ADB** (full per-model steps are also included in `rdx-kit/USING-THE-INSTALLER.md`).
4. Plug your laptop into the center-console Android Auto/CarPlay USB port and accept the RSA debugging prompt on the car screen if shown.
5. After installation finishes, unplug the laptop, switch USB Mode **back to CARPLAY / Android Auto**, and power-cycle the vehicle.

---

## 2. Exact Setup Order (Choose Your Path)

Follow the steps in exact order for your setup so everything connects cleanly on the first try:

### Path A — Existing Hackura Users (Already Using Built-In Hackura Wireless AA)
If you already have Hackura installed on your RDX/TLX and use Hackura's built-in Wireless Android Auto:
1. **Update the vehicle** (keeps all existing settings & paired phones): switch car USB Mode to **ADB** → plug in laptop → run `./install-hackura-launcher.sh vehicle` (Linux) or `.\install-hackura-launcher.ps1 vehicle` (Windows) → switch USB Mode back to **CARPLAY / AA** → restart car.
2. **Install `Hackura Launcher`** on your Android phone (`./install-hackura-launcher.sh phone` or `.\install-hackura-launcher.ps1 phone`).
3. **Set Battery to Unrestricted** for `Hackura Launcher` on your phone.
4. **Sign in to your apps** inside `Hackura Launcher` → **App Accounts** (YouTube, Plex, Spotify, etc.).
5. **Connect in the car:** let Hackura Wireless AA connect normally → in `Hackura Launcher` confirm Settings IP is **`192.168.49.1` / `5299`** → tap **Link Car BT** (`HandsFreeLink`) → tap **Connect Hands-Free Standby**. Done!

### Path B — Aftermarket Wireless AA Dongle Users (SmartBox / OpenBox / AAWireless / Carlinkit — Recommended)
Best choice for drop-free audio without the direct Wireless AA sound stutter:
1. **Install or update the vehicle** (`vehicle` command, switch USB Mode back to **CARPLAY / AA**, restart car) and **install `Hackura Launcher`** on your phone (`phone` command).
2. **Configure Hackura on the car:** open **Hackura Settings** → set **`USB Only`**, turn **`Wireless Android Auto` OFF**, and turn **`Stuck-screen protection` OFF**.
3. **Plug in your aftermarket Wireless AA dongle** into the car's data USB port and pair your phone so Android Auto works wirelessly through the dongle.
4. **Enable Phone Hotspot with Wi-Fi Sharing ON** (and optionally automate it with Samsung Modes & Routines) → connect the **Acura head unit's built-in Wi-Fi** to your phone's hotspot.
5. **Pair the IP & Bluetooth once in `Hackura Launcher`:** check the car's `wlan0` IP in **Cockpit Menu → Connectivity** → enter or auto-find it in **Hackura Launcher → Settings → Find vehicle on Wi-Fi** → tap **Save** → tap **Link Car BT** (pick your connected dongle or `HandsFreeLink`) → tap **Connect Hands-Free Standby**.
6. **Sign in to your apps** via **App Accounts** on the phone → open YouTube, Plex, Spotify, and more directly from your Acura Precision Launcher!

### Path C — Brand-New Users (First-Time Hackura Install)
1. Run `auto` (`./install-hackura-launcher.sh auto` on Linux or `.\install-hackura-launcher.ps1 auto` on Windows) — it guides you through Vehicle (`Check → Compat → Build → Install`) and Phone (`Hackura Launcher`) in one sequence.
2. Disable stock Honda Android Auto for your phone on the car (**Settings → Connections → Android Auto → [Your Phone] → Disable**) so it does not compete with Hackura.
3. Follow **Path A** (if using built-in Wireless AA) or **Path B** (recommended, if using an aftermarket Wireless AA dongle).

---

## 3. Installation — Linux & Windows PowerShell (CLI)

Both platforms use the **exact same straightforward CLI commands** (no GUI required). The vehicle installer always runs a guarded 4-step pipeline (`1. Check → 2. Compat → 3. Build → 4. Install`) and stops immediately if any step fails or your head unit does not match a tested profile.

### Before Installing on the Vehicle
1. Park the car with ignition ON and **unplug your phone**.
2. On the Acura head unit, switch **USB Mode** to **ADB** (see `rdx-kit/USING-THE-INSTALLER.md`).
3. Connect your laptop via USB to the **vehicle's Android Auto / CarPlay USB port** (the center console data port).

### Option A — Linux (`install-hackura-launcher.sh`)

```bash
cd ~/Projects/Hackura-Precision-Launcher
chmod +x install-hackura-launcher.sh

# Interactive CLI menu
./install-hackura-launcher.sh

# Direct commands
./install-hackura-launcher.sh auto          # Guided full install: Toolchain -> RDX/TLX -> Phone
./install-hackura-launcher.sh vehicle       # Install/update on Acura RDX or TLX (aliases: car, rdx, tlx)
./install-hackura-launcher.sh phone         # Install Hackura Launcher on connected Android phone
./install-hackura-launcher.sh build-phone   # Rebuild & sign HackuraLauncher.apk from phone-app/ source
./install-hackura-launcher.sh setup         # Download & verify Linux toolchain into rdx-kit/prereqs/
./install-hackura-launcher.sh vehicle-menu  # Vehicle tools: Check, Compat, Uninstall, SaveLogs, Devices
```

### Option B — Windows PowerShell (`install-hackura-launcher.ps1`)
Works on **Windows PowerShell 5.1** (built into Windows 10/11) and **PowerShell 7+**.

> **Important for Windows Users — Do NOT Double-Click `install-hackura-launcher.ps1`:**
> Double-clicking a `.ps1` file in Windows File Explorer will **not** run the installer (Windows opens it in Notepad or closes it immediately). You must open **PowerShell inside the extracted project folder** and run the command there.

#### Step-by-Step (Windows)
1. Extract the downloaded ZIP file.
2. Open the extracted folder containing `install-hackura-launcher.ps1`.
3. Open PowerShell directly in that directory by typing `powershell` in the File Explorer address bar and pressing **Enter**.
4. If Windows blocks script execution (`Running scripts is disabled on this system` / `PSSecurityException` / `UnauthorizedAccess`), allow scripts for this PowerShell session only:
   ```powershell
   Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass -Force
   ```
5. Run the installer from the same PowerShell window:
   ```powershell
   # Interactive CLI menu
   .\install-hackura-launcher.ps1

   # Or direct commands
   .\install-hackura-launcher.ps1 auto          # Guided full install: RDX/TLX -> Phone
   .\install-hackura-launcher.ps1 vehicle       # Install/update on Acura RDX or TLX (aliases: car, rdx, tlx)
   .\install-hackura-launcher.ps1 phone         # Install Hackura Launcher on connected Android phone
   .\install-hackura-launcher.ps1 build-phone   # Rebuild & sign HackuraLauncher.apk from phone-app\ source
   .\install-hackura-launcher.ps1 vehicle-menu  # Vehicle tools: Check, Compat, Uninstall, SaveLogs, Devices
   ```

> **Note:** `Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass -Force` is temporary, requires **no Administrator privileges**, applies only to the current PowerShell window, and automatically restores your previous policy when you close PowerShell. (See also [Windows — PowerShell Script Execution Disabled](#windows--powershell-script-execution-disabled) in Troubleshooting.)

### After Installing
1. Unplug the laptop from the vehicle and switch car **USB Mode** back from **ADB** to **CARPLAY / Android Auto**.
2. Power the vehicle off completely, wait a few seconds, and turn it back on.
3. Plug your Android phone into the laptop (USB Debugging ON) and run `phone` if you didn't run `auto`.

---

## 4. Updating Later (Vehicle & Phone)

Updating keeps **all of your settings, themes, clocks, wallpapers, your name, paired phones, and signed-in accounts** — no uninstall needed.

### Updating the Phone App (`Hackura Launcher`) — No Laptop Required
Most future improvements (web app fixes, new streaming sites, Standby & voice improvements) ship in the phone app alone and remain backwards-compatible with your vehicle:
- **From the app (fastest):** open **Hackura Launcher → Updates → Check for updates**. Android asks you to confirm the first time. When you open the new version, it shows what changed. The [changelog](CHANGELOG.md) says which versions also need the vehicle updated; the app tells you too when it connects to an older vehicle version.
- **By hand:** download the latest `HackuraLauncher-*.apk` from [Releases](https://github.com/yeskoldj/Hackura-Precision-Launcher/releases/latest) on the phone and tap it.
- **Or via Laptop CLI:** Pull/download the latest release and run `./install-hackura-launcher.sh phone` (Linux) or `.\install-hackura-launcher.ps1 phone` (Windows).

### Updating Hackura on the Vehicle (RDX / TLX) — Same Process as Initial Hackura Install
1. Download the latest release `.zip` (or run `git pull` inside your kit folder). You can jump directly across non-consecutive versions (e.g., `mirror26` → `mirror32`).
2. Park the car, unplug your phone, set the Acura head unit **USB Mode** to **ADB**, and plug your laptop into the center-console Android Auto/CarPlay USB port.
3. Run the guarded vehicle updater (reuses your persistent `owner-key` and installs cleanly in-place via `adb install -r` — preserving all settings, profiles, wallpapers, and phone pairings):
   - **Linux:** `./install-hackura-launcher.sh vehicle`
   - **Windows PowerShell:** `.\install-hackura-launcher.ps1 vehicle`
4. Unplug the laptop, switch car **USB Mode** back to **CARPLAY / Android Auto**, and restart the vehicle.

> **Persistent Owner Signing Key (Survives New Release ZIP Folders):**
> - Your local vehicle signing key (`owner-signing.p12` + `owner-signing.pass`) is stored **outside** the extracted release folder so future ZIP updates keep the exact same APK signature automatically:
>   - **Windows:** `%LOCALAPPDATA%\Hackura\owner-key\`
>   - **Linux / macOS:** `~/.config/hackura/owner-key/`
> - If you previously installed from an older release folder (such as `mirror26`–`mirror31`), the installer automatically migrates `rdx-kit/owner-key/` when unambiguous and verifies its SHA-256 certificate against the APK installed on your car before building.
> - **Keep your `owner-key` private:** never commit or share `owner-signing.p12` or `owner-signing.pass`. If you switch laptops, copy that folder to the new computer's persistent path above to keep seamless in-place updates.

---

## 5. Connection Guide: Wireless AA, Dongle, or Wired USB + Hotspot

Hackura Precision Launcher works in **three ways**:
- **Setup A:** Direct Wireless Android Auto built into Hackura (no dongle, no hotspot).
- **Setup B:** External USB Wireless Android Auto dongle + Phone Mobile Hotspot (with *Wi-Fi Sharing*).
- **Setup C:** **Wired USB Android Auto + Phone Mobile Hotspot (no dongle, no *Wi-Fi Sharing* needed — works on any Android phone).**

### Setup A — Direct Wireless Android Auto (No Dongle)
Use this if you do not have a wireless Android Auto USB dongle.

1. On the Acura head unit, open **Hackura Settings** and enable **Wireless Android Auto**.
2. Pair your phone over Bluetooth to the vehicle (`HandsFreeLink`) and leave Wi-Fi enabled.
3. Wait for Wireless Android Auto to connect (the head unit creates a Wi-Fi Direct network where the car's IP is typically **`192.168.49.1`**).
4. On your phone, open **Hackura Launcher**:
   - Tap **Settings** → verify Receiver IP is **`192.168.49.1`** and TCP port is **`5299`**.
   - Tap **Link Car BT** and select your car (`HandsFreeLink`) so Standby connects automatically whenever you start the car.
   - Tap **Connect Hands-Free Standby**.

> **Known Direct Wireless AA Audio Quirk:** When using the head unit's built-in Wireless Android Auto directly, audio may occasionally stutter, freeze, or cut out on some phones/drives. **Setup B (Wireless AA Dongle) eliminates this audio issue** and is strongly recommended for daily use.

---

### Setup B — Recommended: Wireless Android Auto Dongle (SmartBox / OpenBox / AAWireless / Carlinkit)
Using a dedicated USB Wireless Android Auto adapter plugged into the Acura's data USB port delivers **far cleaner, drop-free audio** compared to direct head-unit Wireless AA.

Because the wireless dongle creates its own isolated Wi-Fi link with your phone, **Android Auto runs through the dongle** while **Hackura Launcher streaming (`TCP 5299`) needs an IP network path between your phone and the Acura head unit**. The cleanest, hands-free way to provide that IP path is enabling **Mobile Hotspot with Wi-Fi Sharing** on your phone.

#### Step 1 — Configure Hackura on the Acura Head Unit (Once)
1. Open **Cockpit Menu → About → Hackura Settings** (or hold the Side Panel button to open Hackura Settings).
2. Set Android Auto connection mode to **`USB Only`**.
3. Turn **`Wireless Android Auto`** **OFF**.
4. Turn **`Stuck-screen protection`** **OFF** (recommended with USB dongles).
5. Plug your Wireless AA dongle (e.g., SmartBox / OpenBox) into the car's AA USB port and pair your phone to the dongle normally so Android Auto connects wirelessly.

#### Step 2 — Connect the Acura Head Unit to Your Phone's Hotspot (Once)
1. On your Android phone (e.g., Samsung Galaxy / Fold):
   - Open **Settings → Connections → Mobile Hotspot and Tethering → Mobile Hotspot**.
   - Open **Configure → Advanced** and turn **Wi-Fi Sharing ON**. *(This lets your phone stay connected to the Wireless AA dongle's Wi-Fi while simultaneously sharing a local hotspot to the car!)*
   - Turn **Mobile Hotspot ON**.
2. On the Acura head unit:
   - Open Acura's built-in **Settings → Connections → Wi-Fi**.
   - Connect the Acura head unit to your phone's Mobile Hotspot (it will auto-join every time your hotspot turns on).
3. *(Recommended — 100% Automatic on Samsung)*:
   - Open **Samsung Modes & Routines** → create a routine:
     - **If:** Bluetooth device connected → select your Wireless AA dongle (or `HandsFreeLink`).
     - **Then:** Turn **Mobile Hotspot ON**.
   - Now every time you start the car, your phone automatically turns on the hotspot, the Acura joins it in ~3 seconds, and both Android Auto and Hackura Launcher work completely hands-free!

#### Step 3 — Pair Receiver IP & Bluetooth in Hackura Launcher (Once)
1. On the Acura head unit, open **Cockpit Menu → Connectivity** and note the car's `wlan0` IP address (e.g., `192.168.xx.xx`).
2. On your phone, open **Hackura Launcher**:
   - Tap **Settings → Find vehicle on Wi-Fi** (or type the car's `wlan0` IP manually, port `5299`), then tap **Save**.
   - *(Important: enter the **car's** IP from Cockpit Menu, NOT your phone's IP!)*
   - Tap **Link Car BT** and select your connected dongle (`SmartBox` / `OpenBox`) or `HandsFreeLink` (connected devices appear at the top).
   - Tap **Connect Hands-Free Standby**.

---

### Setup C — Wired USB Android Auto + Phone Hotspot (No Dongle, Any Android Phone)
You are **not** limited to wireless Android Auto or aftermarket dongles. Setup C works **identically to Setup B — just without the dongle**:

- **USB cable** carries full-screen **Android Auto** and drop-free wired audio (zero wireless audio stutter).
- **Phone Mobile Hotspot** gives the Acura head unit an IP address over Wi-Fi so **Hackura Launcher** can open the `TCP 5299` tunnel for YouTube, Netflix, Plex, Spotify, Voice Search, and Now Playing.
- **No *Wi-Fi Sharing* required:** because Android Auto runs over the USB cable, your phone's Wi-Fi is free — so this works on **any Android phone** (Google Pixel, Samsung, OnePlus, Motorola, etc.), even models that do not support *Wi-Fi Sharing*.

#### Quick Steps
1. On the Acura head unit (**Cockpit Menu → About → Hackura Settings**): set connection mode to **`USB Only`** and turn **`Wireless Android Auto`** **OFF**.
2. Plug your Android phone directly into the Acura's center-console Android Auto USB port with a good USB data cable.
3. Turn **Mobile Hotspot ON** on your phone (or automate it with *Modes & Routines* / Tasker whenever `HandsFreeLink` Bluetooth connects) and join the Acura head unit's Wi-Fi to that hotspot once.
4. On your phone, open **Hackura Launcher → Settings → Find vehicle on Wi-Fi**, tap **Save**, link `HandsFreeLink` under **Link Car BT**, and tap **Connect Hands-Free Standby**.

> **Why Mobile Hotspot instead of pure USB or Bluetooth Tethering?**
> - Android restricts the wired USB AOAP channel exclusively to Android Auto, so third-party companion apps cannot share that same USB pipe alongside wired AA.
> - **Bluetooth Tethering (PAN)** can technically pass an IP address on some head units, but Bluetooth bandwidth (~1–2 Mbps) is too slow for smooth 720p H.264 video streaming. Wi-Fi Mobile Hotspot easily sustains full-speed 60 fps streaming with low latency.

---

## 6. First-Time Setup & App Accounts (Phone Sign-In)

Signing in on a car touchpad is tedious, so **Hackura Launcher** includes a built-in **Phone Sign-In browser** that shares the exact same WebView cookies and storage with the car screen.

1. Open **Hackura Launcher** on your phone.
2. Scroll to **CAR LAUNCHER APPS & ORDER** and tap **`App Accounts · Sign in on Phone`**.
3. Pick an app (e.g., **YouTube**, **Plex**, **Spotify**, **Netflix**, **Crunchyroll**):
   - Sign in normally using your phone's keyboard, password manager, autofill, or 2FA.
   - As soon as login completes, the top bar pill automatically turns green (**`✓ Signed in`**).
   - Tap **`Done`**.
4. Back in the main app:
   - The button updates to **`App Accounts (N signed in)`**.
   - Signed-in apps display a green **`✓ Signed in`** badge in both the **App Accounts** picker and your **Car Launcher Apps** list.
   - Tapping an already signed-in app in **App Accounts** lets you **Open / Switch Account** or **Sign out** (which cleanly wipes that app's cookies and saved car session).

---

## 7. Using Precision Launcher, 1-Tap Voice Search & Multi-App Warm Standby

### Multi-App Warm Standby (Up to 4 Live Apps in Memory)
- You do **not** need to touch your phone once Standby is active.
- Tap any app tile on your Acura screen (**YouTube**, **Plex**, **Spotify**, **Netflix**, **Crunchyroll**, **Browser**, or custom apps) — it opens on a private 2nd virtual display while your phone screen stays completely free.
- **4-App Instant Resume Pool:** Up to **4 apps stay warm simultaneously in RAM** (paused at 0% video/GPU bandwidth when hidden). Switching between **YouTube → Android Auto → Plex → YouTube** resumes each app in ~20 ms right where you left off **without reloading from scratch**.
- Opening a **5th app** cleanly evicts the least-recently-used app while saving its URL and video timestamp on disk for **12 hours** for fast resume.

### Vehicle Touchpad Controls
| Where | Control | Action |
|---|---|---|
| **Precision Launcher** | Slide touchpad | Move cursor + live frosted-glass card hover glow |
| **Precision Launcher** | Press touchpad | Launch Android Auto or selected Car App |
| **Precision Launcher** | **Cockpit Menu** button | Open / close Cockpit Menu |
| **Precision Launcher** | Hold **Back** | Minimize to stock Acura Home |
| **Anywhere** | Press **Side-Panel button** | Next screen: Android Auto → active app (full screen) → split screen (Android Auto + active app) → Precision Launcher → Android Auto. With no app open, alternates Android Auto ↔ Precision Launcher |
| **Inside any Car App** | Slide / Press | Move cursor / click & drag (supports `Direct` default or optional `Trackpad` relative mode in *Cockpit Menu → Touchpad*) |
| **Inside any Car App** | Slide right edge | Precision proportional scroll up / down |
| **Inside any Car App** | Short **Back** | Browser Back (at first page, exits directly to Precision Launcher) |
| **Inside any Car App** | Hold **Back** or tap **`Launcher`** in floating HUD | Minimize app to warm Standby and return to Precision Launcher |

### Floating HUD, On-Screen Keyboard & 1-Tap Voice Search From Your Phone
- **1-Tap Voice Search (Fastest Way to Search Any Open App):**
  1. Open any app on your Acura screen (for example **YouTube**, **YT Music**, **Spotify**, **Netflix**, **Crunchyroll**, **Google Browser**, or **Plex**).
  2. Open **Hackura Launcher** on your phone and tap **`Voice`** (under **VOICE & QUICK SEARCH TO CAR**).
  3. Just speak what you want to search — **Hackura Launcher automatically searches directly inside whichever app is currently open on the car screen!**
     - If **YouTube** is open (or you are on the Precision Launcher in Standby) → immediately searches **YouTube**.
     - If **Spotify**, **YT Music**, **Netflix**, **Crunchyroll**, **Google**, **Twitch**, **Prime Video**, **Tubi**, or **SoundCloud** is open → immediately searches **inside that open app**.
     - If **Plex** or a custom web app is open → types and submits your spoken query directly into that page's search bar.
  4. You can also type text in the search box and tap **`Open / Search`** (to search or open a URL) or **`Type in Page`** (to inject text straight into the active input field on the car screen).
- **In-Car Floating HUD:** The top glass bar (`←`, `→`, `↻`, `Home`, `Keys`, `Voice`, `Map`, `✕`, `Launcher`) auto-hides after 5 seconds for full-screen video. Tap the small top-center **`••• Menu`** pill anytime to bring it back.
- **In-Car Keyboard & Voice:** Tap **`Keys`** for the on-screen QWERTY keyboard (`YT Search`, `URL/Web`, `Type in Page`), or tap **`Voice`** on the car HUD to dictate hands-free through your phone's microphone.

---

## 8. Cockpit Customization (Themes, Wallpapers, 7 Clocks, 6 Animations, 4 Widgets)

One phone, one driver: the car greets whoever's phone is connected, using the name saved in **Hackura Launcher → Settings**. Cockpit settings are saved in the car:

- **5 Ambient Themes** (`Cockpit Menu → Appearance` or phone app): *Racing Red*, *Midnight Blue*, *Emerald Carbon*, *Amber GT*, *Stealth Mono*.
- **Adjustable Text Size** (`Cockpit Menu → Appearance → Text size`): choose **`Standard`**, **`Large`**, or **`Extra Large`** to scale app card titles, subtitles, greeting, Now Playing, idle widgets, and Cockpit Menu text for comfortable reading from the driver's seat.
- **Custom Wallpaper from Phone:**
  1. Ensure **Hackura Launcher** is connected in **Standby** (on the car Launcher, not inside YouTube).
  2. On the car: open **Cockpit Menu → Appearance → Receive photo** (opens a secure 2-minute window).
  3. On the phone: tap **Choose wallpaper**, drag the crop slider to frame `1920×720`, and tap **Send photo**.
  4. The car confirms when saved and applies it immediately.
- **7 Clock Designs** (`Cockpit Menu → Clock`):
  1. **Minimal** — BMW iDrive ultra-clean digital light.
  2. **Chrono** — IWC / Acura Precision brushed-bezel analog chronometer.
  3. **Sport** — italic bold condensed digital with glowing accent bar & colon.
  4. **Stacked** — MBUX / Taycan editorial stacked bold hours over accent minutes.
  5. **Classic** — Maybach / Bauhaus minimalist dress analog dial.
  6. **GT Digital** — NSX / Motorsport dual telemetry digital pods.
  7. **Tacho** — Sport Chrono tachometer analog dial with dynamic glowing minute rev-arc & 12 o'clock TDC stripe.
- **Welcome animation** (phone **Settings → Welcome animation**): your car and your name, each time you start the car. `Precision` (3 s), `Sport` (5 s) or `Off`, with an RDX in Type S style. Any touch, touchpad move or button ends it, and it never plays more than 3 minutes after the start.
- **6 Entrance Animations** (`Cockpit Menu → Appearance → Entrance` or phone **Settings**):
  - `Instant`, `Fade`, `Glide`, `Zoom`, `Cascade` (staggered card waterfall), `Horizon` (luminous horizon sweep).
- **4 Left-Panel Idle Widgets + Optional Speed Widget** (`Cockpit Menu → Appearance → Idle widget`): `Quick`, `Trip`, `Status`, `Clean`, or `Speed`.
- **OEM Speedometer MID Gauges** (`Cockpit Menu → Clock → Cluster MID`): `Off`, `Digital`, `Sport Arc`, `0-60`, or `Speed+Clk`, with `MID top line` (`Auto`, `Time`, `Max Spd`, `Altitude`, `Compass`), `MPH` / `KM/H`, and optional `MID trip` odometer. Auto-yields to Google Maps / Waze turn-by-turn directions. See [docs/CLUSTER-TELEMETRY-ROADMAP.md](docs/CLUSTER-TELEMETRY-ROADMAP.md) for the upcoming separate **OBD-II Bluetooth / KTuner ECU telemetry** expansion (requires an external OBD-II Bluetooth adapter).
  - `Quick` (Phone status + your name + 1-tap `Open Android Auto`), `Trip` (live `DRIVE TIME` timer with `Reset`), `Status` (classic card), `Clean` (open wallpaper).
  - Whenever music plays in Android Auto, the **Now Playing** card (live album art, track info, and vector `|◀`, `▶/||`, `▶|` controls) automatically takes over.
- **Your name:** set it in **Hackura Launcher → Settings** on your phone to personalize the greeting (`GOOD EVENING · YEREMI`). Leave it blank to show the greeting alone.

---

## 9. Using Mode 2 (Landscape Screen Mirror Fallback)

Mode 1 runs web apps on an independent 2nd screen while your phone stays free. Use **Mode 2 (Landscape Screen Mirror)** **only** for native-only Android apps that have no web version or enforce strict hardware Widevine L1 DRM (where a web browser shows a black video screen).

### How to Set Up & Use Mode 2
1. Open **Hackura Launcher** on your phone and expand **`Advanced & Native App Fallback (Mode 2)`**.
2. *(One-time, for car touchpad control)* Tap **`Accessibility`** → enable **`Hackura Launcher Touch Control`** in Android Accessibility Settings.
3. Choose a **Stream Resolution** (`1600×720` or `1280×720` recommended for lowest latency).
4. Leave **`Mode 2 Direct PCM Audio`** **OFF** when your phone is already playing audio to the car via Bluetooth or Android Auto (turning it ON while connected to BT/AA will double-play audio).
5. Tap **`Start Landscape Screen Mirror (Mode 2 Fallback)`** and tap **Start now** on Android's screen capture prompt.
6. Your phone rotates to landscape and mirrors directly to the Acura display. Open any native phone app and control it with the car's touchpad.
7. To stop Mode 2 and return to the car, **Hold Back** on the car touchpad or tap **`Disconnect from vehicle`** in the phone app/notification.

---

## 10. Troubleshooting

### Installation & ADB
- **`adb` shows `unauthorized`:**
  - Make sure you plugged the laptop into the **center console Android Auto / CarPlay USB port**, NOT a charge-only USB port.
  - On the car: confirm USB Mode is set to **ADB**, then accept the RSA fingerprint prompt on screen if shown.
  - On the phone: unlock the phone screen and tap **Allow USB debugging (Always allow)**.
- **Linux `no permissions` on ADB:** Install `android-udev` rules and run `sudo udevadm control --reload-rules && sudo udevadm trigger`.
- **`Compat` did not match:** Do **not** force-install on an untested firmware version. Share the report saved in `rdx-kit/installer/reports/` first.
- **`Signature mismatch` / `INSTALL_FAILED_UPDATE_INCOMPATIBLE` / "no owner signing key was found" when updating from an older ZIP (e.g., `mirror26` → `mirror32`):**
  - Older releases stored your personal signing key inside the extracted ZIP folder (`rdx-kit/owner-key/`). Extracting a newer ZIP into a new folder left that key behind.
  - **The installer will NEVER silently generate a conflicting key or uninstall Hackura automatically.**
  - **To update WITHOUT losing your settings, profiles, or phone pairing (Recommended):**
    1. Open your previous Hackura folder (e.g., the `mirror26` folder) and locate `rdx-kit/owner-key/` (`owner-signing.p12` and `owner-signing.pass`).
    2. Copy those two files into your computer's persistent key folder:
       - **Windows:** `%LOCALAPPDATA%\Hackura\owner-key\`
       - **Linux / macOS:** `~/.config/hackura/owner-key/`
    3. Re-run `.\install-hackura-launcher.ps1 vehicle` (Windows) or `./install-hackura-launcher.sh vehicle` (Linux). It verifies the SHA-256 certificate matches your car and updates cleanly in-place.
  - **If a keystore conflict is reported** (two different keys exist in the persistent folder and `rdx-kit/owner-key/`): the installer prints both SHA-256 fingerprints and flags which one matches the car. Keep the matching key in the persistent folder, move/remove the conflicting legacy `rdx-kit/owner-key/` folder, and re-run.
  - **Only if your old folder was permanently deleted:** run **Uninstall** explicitly from the Vehicle Tools Menu (requires your confirmation, restores car Wi-Fi cleanly, and resets phone pairing & Launcher settings), then run **vehicle** to install cleanly with a new persistent key stored permanently outside the release folder.

### Windows — PowerShell Script Execution Disabled

**Error:**
- `Running scripts is disabled on this system`
- `PSSecurityException`
- `UnauthorizedAccess`

This occurs when Windows PowerShell's execution policy prevents the Hackura installer from running. It is **not** a Hackura Launcher bug.

**Solution:**
1. Extract the downloaded ZIP file.
2. Open the extracted folder containing `install-hackura-launcher.ps1`.
3. Open PowerShell directly in that directory by typing `powershell` in the File Explorer address bar and pressing **Enter**.
4. Execute the following command:
   ```powershell
   Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass -Force
   ```
5. Run the installer from the same PowerShell window:
   ```powershell
   .\install-hackura-launcher.ps1
   ```

**Important:**
- Do not simply double-click the `.ps1` file.
- Only run the installer downloaded from the official Hackura repository.
- This execution policy change is temporary and applies only to the current PowerShell session.
- Administrator privileges are not required to change the process-level execution policy.
- Closing PowerShell automatically restores the previous policy.

### Network, IP & Wireless Dongle Connection
- **`Receiver unreachable` / `EHOSTUNREACH` / `No route to host`:**
  - Verify the car's real IP in **Cockpit Menu → Connectivity** on the Acura screen.
  - Confirm you did **not** type your phone's own IP address into Settings (the app will warn you if you do).
  - If using a **Wireless AA dongle** (`USB Only`): verify your phone's **Mobile Hotspot** (with **Wi-Fi Sharing ON**) is active and that the Acura head unit is connected to that hotspot in Acura Wi-Fi Settings.
  - Confirm your phone and the Acura are on the same Wi-Fi/hotspot subnet (or `192.168.49.x` for direct Wireless AA).
- **Using Tailscale or another VPN (`EPERM` / `Operation not permitted`):**
  - `Hackura Launcher` automatically bypasses VPN socket-bind errors for local LAN IPs (`192.168.x.x` / `10.x.x.x`), **provided** your VPN allows local LAN access.
  - In **Tailscale**: either enable **Allow LAN access** or exclude **Hackura Launcher** in Tailscale's **Split Tunneling / App Exclusion** settings.
- **Connection drops after a brief Wi-Fi glitch or takes long to reopen:**
  - The app looks for the car again by itself for up to 3 minutes. If it still drops on Samsung/Xiaomi/OnePlus, double-check **Battery → Unrestricted** for **Hackura Launcher**.

### Audio & Stability
- **Music/audio stutters or cuts out on Wireless AA:**
  - This is a known head-unit quirk when using direct built-in Wireless AA. Switch to **Setup B (Wireless AA USB Dongle + `USB Only` + Hotspot Wi-Fi Sharing)** — it resolves the audio stuttering completely.
- **Hackura exits back to the stock Acura Home screen:**
  - Turn **Stuck-screen protection OFF** in **Hackura Settings** (especially when using `USB Only` with a wireless dongle).
- **Sound arrives late or early in videos:**
  - Move **Audio sync** on the main screen of the phone app while a video plays, until lips and voice match. It starts at 180 ms, measured with a wireless Android Auto adapter; Bluetooth delay changes from car to car, usually between 100 and 300 ms.
- **The phone does not connect by itself:**
  - Tap **Link Car BT** and choose the device the phone connects to when the car starts: your wireless adapter or `HandsFreeLink`. Keep **Auto-connect** on and the battery setting on **Unrestricted**.
- **No audio from Mode 1 YouTube / Plex:**
  - Ensure your phone is connected to the car's Bluetooth / Android Auto audio output and media volume is up on both the phone and vehicle.

### Wallpapers, Accounts & Video Playback
- **`Send photo` says not connected / declines upload:**
  1. Make sure you are on the **Precision Launcher** screen (exit YouTube/Browser first so the phone is in **Standby**).
  2. Tap **Cockpit Menu → Appearance → Receive photo** on the car **first** (2-minute window).
  3. Immediately tap **Send photo** on the phone.
- **App still asks to sign in / `Signed in` badge not shown:**
  - Open **App Accounts** on the phone, sign in, wait for the page to finish loading, and tap **Done** (confirm **Yes, Signed in** if prompted for a custom/self-hosted app).
  - If an account gets stuck, tap the app in **App Accounts → Sign out**, then sign in fresh.
- **Black video screen on Netflix / Prime Video / Disney+ (DRM):**
  - Widevine L3 is enabled automatically in Mode 1, which works for YouTube, Plex, Crunchyroll, Spotify, Pluto, Tubi, and many web players. Some DRM services restrict WebView playback depending on device/account — for those, use **Mode 2 (Landscape Screen Mirror)**.
- **Uninstalling / Returning to Stock:**
  - Run `./install-hackura-launcher.sh vehicle-menu` (Linux) or `.\install-hackura-launcher.ps1 vehicle-menu` (Windows) → choose **Uninstall Hackura from vehicle**.

---

## 11. Credits, License & Verification

- **Core Hackura & Acura RDX/TLX Reverse Engineering:** **[bustinjon](https://github.com/bustinjon/RDX-ReverseEngineering-public)** — all credit for Hackura's Android Auto engine, compatibility profiles, and vehicle builder goes to `bustinjon`.
- **Precision Launcher UI, Multi-App Warm Standby, `Hackura Launcher` Android App, and Linux/Windows CLI Installers:** **Yeremi Rosa (`@yeskoldj`)**.
- **Support Development:**
  - Support **bustinjon** (Core Hackura creator): **[ko-fi.com/bustinjon](https://ko-fi.com/bustinjon)**
  - Support **Yeremi Rosa (`@yeskoldj`)** (Precision Launcher & Hackura Launcher): **[ko-fi.com/yeskoldj](https://ko-fi.com/yeskoldj)** · **[buymeacoffee.com/Yeskoldj](https://buymeacoffee.com/Yeskoldj)**
- **License:** Original components (`phone-app/`, Precision Launcher UI extensions, and CLI wrappers) are released under the **MIT License** (see `LICENSE`). Core Hackura components remain credited to `bustinjon/RDX-ReverseEngineering-public`. No proprietary Honda/Acura binaries are distributed in this repository.

Host verification tests:
```bash
python3 tests/test-connection.py
python3 tests/test-cockpit.py
python3 tests/test-frame-delay.py
python3 tests/test-whats-new.py
```
