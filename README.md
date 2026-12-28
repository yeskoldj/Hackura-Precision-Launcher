<div align="center">

# Hackura Precision Launcher

**Fullscreen Android Auto, Car Cockpit Launcher, Native Sport MID & No-Root Android Companion**
for **Acura RDX (2019–2021)** & **Acura TLX (2021–2023)**

Built on top of **[Hackura T400 by bustinjon](https://github.com/bustinjon/RDX-ReverseEngineering-public)**

[![Latest Release](https://img.shields.io/badge/Release-v5.6.6--mirror35-E11D48?style=flat-square)](https://github.com/yeskoldj/Hackura-Precision-Launcher/releases/latest)
[![CI](https://github.com/yeskoldj/Hackura-Precision-Launcher/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/yeskoldj/Hackura-Precision-Launcher/actions/workflows/ci.yml)
[![Vehicles](https://img.shields.io/badge/Vehicles-Acura%20RDX%2019--21%20%C2%B7%20TLX%2021--23-0EA5E9?style=flat-square)](#requirements)
[![Android](https://img.shields.io/badge/Phone-Android%2010%2B%20%C2%B7%20No%20Root-16A34A?style=flat-square)](#requirements)
[![License: MIT](https://img.shields.io/badge/License-MIT-F59E0B?style=flat-square)](LICENSE)
[![Support](https://img.shields.io/badge/Support-Ko--fi%20%2F%20Coffee-FF5E5B?style=flat-square)](#support-the-project)

[**Quick Install (Windows & Linux)**](#quick-install-windows--linux) · [**Troubleshooting**](#quick-troubleshooting-if-you-see-x--do-y) · [**Download Latest Release**](https://github.com/yeskoldj/Hackura-Precision-Launcher/releases/latest) · [**Connection Guide**](#connection-guide-wireless-dongle-or-wired) · [**Changelog**](CHANGELOG.md) · [**Support**](#support-the-project)

<br>

![Hackura Precision Launcher 1920x720 Cockpit Preview](docs/media/precision-launcher-hero.png)

*1920×720 Acura Precision Launcher (`mirror35`): Racing Red theme, Sport clock, Sport View shortcut, and 1-button switching.*

</div>

---

## Quick Install (Windows & Linux)

The installer is automated (`Check → Compat → Install`) and takes **~10 seconds** using the official **Universal Zero-OEM APK** (zero JDK/SDK download needed). **You only need a laptop ONCE — every future vehicle and phone update installs 1-tap from your Android phone over Wi-Fi straight from GitHub.**

### Before You Plug In (30 Seconds)
1. Park the car with ignition **ON** and **unplug your phone**.
2. On the Acura screen: **Settings → System → About** → tap **Build Number** 7 times (first time only).
3. Open **Settings → System → Developer Options** → enable **USB Debugging** and switch **USB Mode** to **ADB** (full per-model steps: [`rdx-kit/USING-THE-INSTALLER.md`](rdx-kit/USING-THE-INSTALLER.md)).
4. Connect your laptop with a **USB data cable** to the **center-console Android Auto / CarPlay USB port** and accept the RSA prompt on the car screen if shown.

### Windows (Recommended — Built into Windows 10/11, No Admin Required)
> **Use `install-hackura-launcher.cmd`** — do not double-click `install-hackura-launcher.ps1` (Windows opens `.ps1` files in Notepad).

1. Download and extract the latest release ZIP from [**Releases**](https://github.com/yeskoldj/Hackura-Precision-Launcher/releases/latest) (or `git clone`).
2. Double-click **`install-hackura-launcher.cmd`** — it automatically runs the guided installer (`Vehicle → Phone`) with a temporary, process-scoped execution policy (no permanent Windows policy changes, no administrator rights required, respects enterprise Group Policy, and works in folders with spaces).
3. Optional direct commands from Command Prompt or PowerShell:
   ```bat
   install-hackura-launcher.cmd auto
   install-hackura-launcher.cmd vehicle
   install-hackura-launcher.cmd phone
   install-hackura-launcher.cmd vehicle-menu
   ```
   *(Advanced PowerShell users can still run `powershell -NoProfile -ExecutionPolicy Bypass -File .\install-hackura-launcher.ps1 auto` directly. Note: Authenticode code signing for Windows scripts is planned as a future distribution improvement for SmartScreen and strict corporate environments.)*

### Linux (`bash`)
Uses the prebuilt Universal Zero-OEM APK directly (no JDK/SDK build needed unless keeping a legacy per-owner key).

```bash
chmod +x install-hackura-launcher.sh
./install-hackura-launcher.sh auto
```
*(Other direct commands: `vehicle` · `phone` · `setup` · `vehicle-menu`.)*

### Right After Installing
1. Unplug your laptop and **power the vehicle completely OFF and back ON**. Power-cycling automatically exits ADB mode and restores **CarPlay / Android Auto** USB mode (no manual switch back required).
2. On the Acura screen, disable Honda's stock Android Auto for your phone (**Settings → Connections → Android Auto → [Your Phone] → Disable**) so it does not compete with Hackura.
3. On your Android phone, set **Settings → Apps → Hackura Launcher → Battery → Unrestricted**.
4. When the car boots and shows Honda's *"Non authorized"* popup, tap **Dismiss** (*never tap "Remove all"*).

> **IMPORTANT — Preventing Factory Acura OTA Updates from Breaking Hackura:**
> 1. On the Acura head unit, open **Home → System Updates → MENU → Auto Download** and turn **Auto Download OFF / Disallow** for every saved Wi-Fi network (home Wi-Fi and phone hotspot).
> 2. Acura's cellular TCU module has no permanent "master off" switch for background update checks, so an update notification may still appear — **Acura does not force-install firmware silently without your confirmation**. If prompted (**"Install Now"** or **"Install while Vehicle OFF"**), always **postpone/decline** until Hackura confirms compatibility with that firmware.
> 3. If you ever choose to install a factory Acura OTA update later, **uninstall Hackura first** (Dealer Mode or laptop Uninstall), apply the factory update on a stock head unit, and run `Compat` before reinstalling.

---

## Quick Troubleshooting (If You See X → Do Y)

| What you see | What to do |
|---|---|
| **Windows: `Running scripts is disabled on this system` / `PSSecurityException`** | Double-click **`install-hackura-launcher.cmd`** instead of running `.ps1` directly (uses a temporary process-scoped policy, no Admin needed). If a corporate Group Policy blocks unsigned scripts even via `.cmd`, run from a personal PC without enforced GPO. |
| **Windows: Double-clicking `.ps1` opens Notepad** | Double-click **`install-hackura-launcher.cmd`** (not `.ps1`). |
| **Phone not detected / `unauthorized` / `offline` during Stage 2** | The installer pauses with `[R] Retry`, `[S] Skip`, and `[C] Cancel` without reinstalling the vehicle. Unplug the car first, use a USB **data** cable (not charge-only), enable USB debugging, unlock the phone, tap **Allow**, and press `R`. |
| **`adb` shows `unauthorized` or no vehicle found** | Confirm you are plugged into the **center-console Android Auto/CarPlay USB port** (data cable, not charge-only), car USB Mode is **ADB**, and tap **Allow** on the car's RSA prompt. |
| **Linux: `no permissions` on ADB** | Install `android-udev` rules and run `sudo udevadm control --reload-rules && sudo udevadm trigger`. |
| **`Compat` did not match** | Do **not** force-install. Open an issue with the report saved in `rdx-kit/installer/reports/`. |
| **`Signature mismatch` / `INSTALL_FAILED_UPDATE_INCOMPATIBLE` (updating from `mirror26`–`mirror31`)** | Copy `rdx-kit/owner-key/` (`owner-signing.p12` + `owner-signing.pass`) from your older Hackura folder into `%LOCALAPPDATA%\Hackura\owner-key\` (Windows) or `~/.config/hackura/owner-key/` (Linux/macOS), then re-run `vehicle`. Zero settings lost. |
| **Phone won't connect (`No route to host` / `EPERM` with Tailscale or VPN)** | Check the car's real IP in **Cockpit Menu → System → Connectivity**. If using Tailscale/VPN, enable **Allow LAN access** or exclude **Hackura Launcher** in Split Tunneling. |
| **Audio stutters on built-in Wireless AA** | Known head-unit Wireless AA quirk. Use **Setup B (Wireless AA USB dongle + `USB Only` + Phone Hotspot)** for drop-free audio. |
| **Returning to stock / going to the dealership** | Open **Hackura Settings → Developer → Clean Uninstall (Dealer Mode)** (2-tap confirm restores Wi-Fi, Accessibility, and stock settings cleanly) — or run `vehicle-menu` → **Uninstall** from your laptop. |

---

## Support the Project

Hackura Precision Launcher is free, open-source, and built for the Acura RDX/TLX community in our spare time. If it improved your daily drive and you'd like to buy us a coffee:

- **Precision Launcher, Phone App & Installers (`@yeskoldj`):** [**Ko-fi**](https://ko-fi.com/yeskoldj) · [**Buy Me a Coffee**](https://buymeacoffee.com/Yeskoldj)
- **Core Hackura & Acura Reverse Engineering (`bustinjon`):** [**Ko-fi**](https://ko-fi.com/bustinjon) · [Upstream Repo](https://github.com/bustinjon/RDX-ReverseEngineering-public)

*(Also available anytime via GitHub's **Sponsor** button at the top of this repository.)*

---

> **SAFETY & OPERATOR RESPONSIBILITY DISCLAIMER:**
> This open-source software is designed for **parked use and passenger entertainment only**. Never watch video or interact with distracting screens while driving, and always obey all local, state, and national traffic laws. By installing, accepting the in-app notice, or using this software, the **vehicle owner and operator assume 100% sole responsibility** for vehicle operation and for how this software is used in the vehicle — **including by any family member, friend, guest, or other driver**. This software is provided **"AS IS"** without warranty of any kind; the developers assume zero liability for any accident, injury, citation, or damage.

---

## What's Inside

- **1920×720 Precision Cockpit Launcher:** 5 themes, 7 clocks, custom phone wallpapers, adjustable **Text Size** (`Standard` / `Large` / `Extra Large`), welcome animation (RDX / TLX Type S style), and standalone launch even with no phone connected.
- **6-Category Fullscreen Cockpit Menu & Dark-Glass Hackura Settings:** driver-legible typography, live previews, right-edge touchpad scroll strip support, per-category Reset to Default, and 2-tap **Clean Uninstall (Dealer Mode)**.
- **Car Video & Web Apps (Phone Stays Free):** YouTube, Plex, Spotify, Netflix, Crunchyroll, Browser, and custom sites with up to **4 apps in Warm Standby** (~20 ms switching) plus **1-tap Voice Search** into the open app.
- **Split Screen with Android Auto:** video beside Android Auto maps (Coolwalk & AA 18.3+ Cielo, Dark & Light Mode) with touchpad control on both sides (`Direct` or optional `Trackpad` pointer mode).
- **OEM Speedometer MID Gauges & Native Sport Cockpit (No Root, $0 Hardware):**
  - Classic MID: `Digital`, `Sport Arc (Type S)`, `0–60 Timer`, `Speed+Clk`, and theme-colored **Nav MID Arrow + Speed** (auto-yields to Google Maps / Waze).
  - Native Sport Cockpit: real Acura OEM **G-Force radar**, **IDS Drive Mode** theme sync (`Snow`, `Comfort`, `Sport`, `Sport+`), automatic Solar/LCD Day & Night, fullscreen `1920×720` Sport View, and sharp native `120×120` Sport MID gauges (`G+Speed`, `G-Radar`, `IDS Bar`). *(Optional future OBD-II Bluetooth expansion: see [Cluster Telemetry Roadmap](docs/CLUSTER-TELEMETRY-ROADMAP.md)).*
- **Wireless Updates from Your Phone:** the phone app updates itself from GitHub, and **Send Vehicle Update (.apk over Wi-Fi)** lets you push signed vehicle updates straight to your Acura and install from **Cockpit Menu → System → Updates** (parked-only, native Android confirmation).

<details open>
<summary><strong>Screenshots: Cockpit Menu, Precision Settings, Sport Cockpit &amp; Phone App (v5.6.6 / mirror35)</strong></summary>

<br>

**Fullscreen 6-Category Cockpit Menu (`Appearance` &amp; `Cluster &amp; Sport`)**
![Cockpit Menu on the car display](docs/media/cockpit-menu.png)

![Cluster and Sport MID controls](docs/media/cockpit-cluster-sport.png)

**Precision Dark-Glass Hackura Settings &amp; 2-Tap Clean Uninstall**
![Precision Dark-Glass Hackura Settings](docs/media/hackura-settings.png)

**Native Sport Cockpit View (G-Meter, Speed &amp; 120×120 Sport MID)**
![Native Sport Cockpit View](docs/media/sport-cockpit.png)

**Hackura Launcher Android App (`v5.6.6` — 1-Tap GitHub Vehicle Wi-Fi OTA)**
![Hackura Launcher Android app](docs/media/phone-app-preview.png)

</details>

---

## Requirements

- **Vehicles:** **Acura RDX (2019–2021)** and **Acura TLX (2021–2023)** matching a verified `Compat` profile.
- **Phone:** Stock **Android 10+ (API 29+)**, **no root required** (**Android 12+** recommended for hands-free Bluetooth auto-connect). Uses your phone's built-in Android System WebView / Chrome (no extra browser needed).
- **PC / Laptop (First-Time Setup):** Windows 10/11 (built-in PowerShell) or Linux x86_64 (`bash`, `curl`, `tar`, `unzip`) + a USB **data** cable.

---

## Connection Guide (Wireless, Dongle, or Wired)

Pick whichever matches how you run Android Auto:

### Setup A — Built-In Hackura Wireless AA (No Dongle)
1. On the car (**Hackura Settings**): turn **Wireless Android Auto ON**.
2. Pair Bluetooth (`HandsFreeLink`) and leave phone Wi-Fi on.
3. In **Hackura Launcher** on your phone: confirm IP **`192.168.49.1` / `5299`**, tap **Link Car BT** (`HandsFreeLink`), and tap **Connect Hands-Free Standby**.

### Setup B — Recommended: Wireless AA USB Dongle (SmartBox / OpenBox / AAWireless / Carlinkit)
Eliminates built-in Wireless AA audio stutter.
1. On the car (**Hackura Settings**): set **`USB Only`**, turn **`Wireless Android Auto` OFF**, and **`Stuck-screen protection` OFF**.
2. Plug your wireless dongle into the car's AA USB port and pair your phone to it.
3. On your phone: enable **Mobile Hotspot** with **Wi-Fi Sharing ON** *(tip: automate with Samsung Modes & Routines when dongle/car BT connects)*, and connect the Acura head unit's Wi-Fi to your hotspot once.
4. In **Hackura Launcher**: tap **Settings → Find vehicle on Wi-Fi** (verify against **Cockpit Menu → System → Connectivity**) → **Save** → **Link Car BT** → **Connect Hands-Free Standby**.

### Setup C — Wired USB Android Auto + Phone Hotspot (No Dongle, Any Android Phone)
Works on any Android phone (no *Wi-Fi Sharing* required):
1. On the car (**Hackura Settings**): set **`USB Only`** and turn **`Wireless Android Auto` OFF**.
2. Plug your phone into the car's center-console AA USB port with a data cable.
3. Turn **Mobile Hotspot ON** and join the Acura head unit's Wi-Fi to it once.
4. In **Hackura Launcher**: **Settings → Find vehicle on Wi-Fi** → **Save** → **Link Car BT** (`HandsFreeLink`) → **Connect Hands-Free Standby**.

---

## Updating Later (Phone & Vehicle)

Updating preserves **all settings, themes, clocks, wallpapers, profiles, and phone pairings**.

- **Phone App (`Hackura Launcher`):** Open **Hackura Launcher → Updates → Check for updates** (downloads & installs straight from GitHub Releases, no laptop required).
- **Vehicle over Wi-Fi (1-Tap GitHub Phone OTA — `mirror35+`):** Once installed with the Universal Zero-OEM build, **Hackura Launcher** detects new vehicle releases on GitHub automatically. Tap **`Download & Update Vehicle to mirrorXX (Wi-Fi)`** while connected in Standby, then tap **Install** on your Acura screen in **Cockpit Menu → System → Updates** (while parked). You can also send a local `.apk` file anytime with **`Send Local Vehicle APK`**.
- **Upgrading from a legacy `owner-key` build (`mirror16`–`mirror34`):** Run `.\install-hackura-launcher.ps1 vehicle` (Windows) or `./install-hackura-launcher.sh vehicle` (Linux) once — the installer will ask whether to switch once to the **Universal Zero-OEM** build (Recommended: 1-tap Phone Wi-Fi OTA from GitHub forever) or keep your legacy `owner-key` build in-place (`%LOCALAPPDATA%\Hackura\owner-key\` on Windows · `~/.config/hackura/owner-key/` on Linux/macOS). **Never share or commit private signing keys.**

---

<details>
<summary><strong>Daily Usage Guide: Phone Sign-In, Touchpad Controls, Voice Search, Wallpapers & Mode 2</strong></summary>

### 1. Sign In on Your Phone (`App Accounts`)
Open **Hackura Launcher → App Accounts · Sign in on Phone**, pick YouTube / Plex / Spotify / Netflix / Crunchyroll, sign in with your phone keyboard/password manager, and tap **Done** once the pill turns **`✓ Signed in`**. Cookies sync automatically to the car screen.

### 2. Touchpad Controls
| Where | Control | Action |
|---|---|---|
| **Anywhere** | **Side-Panel button** | Cycle: Android Auto → Open App → Split Screen → Precision Launcher |
| **Launcher** | Slide / Press | Move cursor / launch app |
| **Launcher / Settings** | Right edge strip | Smooth proportional vertical scroll |
| **Car App** | Short **Back** / Hold **Back** | Browser Back / return to Launcher (keeps app warm in RAM) |
| **Car App** | Top **`••• Menu`** pill | Show floating HUD (`←`, `→`, `↻`, `Home`, `Keys`, `Voice`, `Map`, `✕`, `Launcher`) |

### 3. 1-Tap Voice Search & Audio Sync
- Tap **Voice** (on the phone or car HUD) and speak — it searches directly inside whichever app is currently open on the car screen.
- If video lips and Bluetooth/AA audio don't line up, slide **Audio sync** on the phone app while playing (default `180 ms`).

### 4. Custom Wallpaper from Phone
While on Precision Launcher (Standby), tap **Cockpit Menu → Appearance → Receive Photo** on the car first (2-minute window), then tap **Choose wallpaper → Send photo** on your phone.

### 5. Mode 2 (Landscape Screen Mirror Fallback)
Use **Mode 2** (expand *Advanced & Native App Fallback* in the phone app) only for native-only phone apps or strict Widevine L1 DRM apps. Enable **Hackura Launcher Touch Control** in Android Accessibility once for touchpad control, and leave *Mode 2 Direct PCM Audio* **OFF** when already routed over AA/BT.

</details>

---

## Credits, License & Verification

- **Core Hackura & Acura Reverse Engineering:** **[bustinjon](https://github.com/bustinjon/RDX-ReverseEngineering-public)** — full credit for Hackura's Android Auto engine, compatibility profiles, and vehicle builder. See [`NOTICE.md`](NOTICE.md).
- **Precision Launcher, `Hackura Launcher` Android App, Sport Cockpit & CLI Installers:** **Yeremi Rosa (`@yeskoldj`)**.
- **License:** Original components (`phone-app/`, Precision Launcher UI extensions, and CLI wrappers) are licensed under the **MIT License** ([`LICENSE`](LICENSE)). No proprietary Honda/Acura binaries or keys are distributed in this repository.

```bash
# Run host verification tests
python3 tests/test-connection.py && python3 tests/test-cockpit.py && python3 tests/test-frame-delay.py && python3 tests/test-whats-new.py && python3 tests/test-signing-persistence.py && python3 tests/test-sport-cockpit-telemetry.py && python3 tests/test-vehicle-ota.py && python3 tests/test-base-stability.py && python3 tests/test-windows-installer.py
```
