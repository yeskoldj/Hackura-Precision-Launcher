<div align="center">

# Hackura Precision Launcher

**Fullscreen 1920×720 Android Auto, Precision Car Cockpit, Live OEM Speedometer MID Gauges & No-Root Android Companion**  
for **Acura RDX (2019–2021)** & **Acura TLX (2021–2023)**

Built on top of **[Hackura T400 by bustinjon](https://github.com/bustinjon/RDX-ReverseEngineering-public)**

[![Latest Release](https://img.shields.io/github/v/release/yeskoldj/Hackura-Precision-Launcher?style=flat-square&color=E11D48&label=Release)](https://github.com/yeskoldj/Hackura-Precision-Launcher/releases/latest)
[![CI](https://img.shields.io/badge/CI-Passing-16A34A?style=flat-square)](https://github.com/yeskoldj/Hackura-Precision-Launcher/actions/workflows/ci.yml)
[![Vehicles](https://img.shields.io/badge/Vehicles-Acura%20RDX%2019--21%20%C2%B7%20TLX%2021--23-0EA5E9?style=flat-square)](#supported-vehicles--requirements)
[![Android](https://img.shields.io/badge/Phone-Android%2010%2B%20%C2%B7%20No%20Root-16A34A?style=flat-square)](#supported-vehicles--requirements)
[![License: MIT](https://img.shields.io/badge/License-MIT-F59E0B?style=flat-square)](LICENSE)
[![Support Ysk on Ko-fi](https://img.shields.io/badge/Ko--fi-Support%20Ysk-FF5E5B?style=flat-square&logo=ko-fi&logoColor=white)](https://ko-fi.com/yeskoldj)
[![Support Jono on Ko-fi](https://img.shields.io/badge/Ko--fi-Support%20Jono-FF5E5B?style=flat-square&logo=ko-fi&logoColor=white)](https://ko-fi.com/bustinjon)

[**See Everything It Does**](#visual-tour--everything-you-unlock) · [**Easy 3-Step Install (Non-Technical)**](#easy-3-step-install-windows--no-tech-skills-needed) · [**How to Open Menus**](#how-to-open-every-menu-in-your-car) · [**Connection Setup**](#connection-setup-choose-your-style) · [**Technical / Linux / CLI**](#for-technical-users-linux--cli--developers) · [**Troubleshooting**](#quick-troubleshooting)

<br>

![Hackura Precision Launcher 1920x720 Cockpit Preview](docs/media/precision-launcher-hero.png)

*1920×720 Acura Precision Launcher (`mirror35`): Racing Red theme, Sport clock, Sport View shortcut, and 1-button Side-Panel switching — zero root, zero factory firmware modifications.*

</div>

---

## Visual Tour — Everything You Unlock

### 1. Before vs. After: Fullscreen 1920×720 & Split Screen
Transform Acura's small boxed Android Auto into a true edge-to-edge widescreen cockpit — or run **Google Maps / Waze side-by-side with YouTube, Plex, Spotify, or Netflix** with full touchpad control on **both** sides.

![Before vs After and Split Screen on 1920x720 Acura display](docs/media/before-after-splitscreen.png)

### 2. Live OEM Speedometer MID Gauges & Nav Arrows + Speed ($0 Hardware, No Root)
Turn your factory Acura speedometer screen into a live **`120×120` performance & media display** — **Digital Speed**, **Type S Sport Arc**, **0–60 Sprint Timer**, **Speed + Clock**, **Now Playing MID** *(album artwork, song, artist & progress in `Media Only`, `Media + Speed`, or `Media + Road Info` — suggested by Jono)*, **theme-colored Google Maps / Waze Turn Arrows + Live Speed**, and **Native Acura OEM G-Force / IDS gauges** — with automatic priority for active turn-by-turn navigation.

![8 Live OEM Speedometer MID Gauges](docs/media/cluster-mid-showcase.png)

### 3. Full Personalization: 5 Themes, 7 Clocks, Wallpapers & Welcome Animations
Make the cabin yours: **5 ambient themes** (with optional **IDS Drive Mode** auto-sync for *Snow / Comfort / Sport / Sport+*), **7 cockpit clocks**, **3 driver-legible text sizes**, **custom phone wallpapers**, **RDX / TLX Type S welcome animations**, and **Direct** or laptop-style **Trackpad** cursor control.

![5 Ambient Themes and 7 Precision Cockpit Clocks](docs/media/customization-showcase.png)

### 4. Live UI Previews: Cockpit Menu, Precision Settings, Sport Cockpit & Phone App

<details open>
<summary><strong>Click to expand / collapse live app captures (v5.6.7 / mirror35)</strong></summary>

<br>

**Fullscreen 6-Category Cockpit Menu (`Appearance` &amp; `Cluster &amp; Sport`)**
![Cockpit Menu on the car display](docs/media/cockpit-menu.png)

![Cluster and Sport MID controls](docs/media/cockpit-cluster-sport.png)

**Precision Dark-Glass Hackura Settings &amp; 2-Tap Clean Uninstall (Dealer Mode)**
![Precision Dark-Glass Hackura Settings](docs/media/hackura-settings.png)

**Native Sport Cockpit View (Acura OEM G-Force Meter, Speed, IDS &amp; 120×120 Sport MID)**
![Native Sport Cockpit View](docs/media/sport-cockpit.png)
*(Emulator capture shown idle before connecting to vehicle sensors; live car sessions populate OEM G-Forces, Speed, Altitude, Compass, and IDS Drive Mode automatically.)*

**Hackura Launcher Android Companion App (No Root · 4-App Warm Standby · 1-Tap GitHub Wi-Fi OTA)**
![Hackura Launcher Android app](docs/media/phone-app-preview.png)

</details>

---

## Feature Summary at a Glance

| Category | What You Get |
|---|---|
| **Fullscreen Android Auto** | Uses 100% of the 1920×720 Acura display (Coolwalk & AA 18.3+ Cielo, Dark & Light Mode), direct cursor or relative **Trackpad** mode, right-edge scroll strip, custom steering-wheel button mapping, and optional built-in **Wireless AA** (no dongle). |
| **Precision Cockpit Launcher** | Standalone 1920×720 car launcher (opens even with no phone plugged in), 5 themes, 7 clocks, 3 text sizes (`Standard`/`Large`/`Extra Large`), custom phone wallpapers, RDX/TLX Type S welcome animation, and live Now Playing card. |
| **Car Video & Web Apps** | YouTube, Plex, Spotify, Netflix, Crunchyroll, Browser & custom sites with **4-app Warm Standby** (~20 ms instant switch), **Split Screen** beside AA Maps, **1-tap Voice Search**, and on-phone cookie-synced sign-in — **your phone screen stays free**. |
| **OEM Speedometer MID & Sport Cockpit** | Live `120×120` cluster gauges (`Digital`, `Sport Arc`, `0–60`, `Speed+Clk`, `Now Playing MID` *(Media Only / Media + Speed / Media + Road Info, suggested by Jono)*, `Nav Arrow + Speed`, `G+Speed`, `G-Radar`, `IDS Bar`), real Acura OEM G-Forces, IDS Drive Mode theme sync, Solar/LCD auto Day/Night, and optional future OBD-II expansion ([Roadmap](docs/CLUSTER-TELEMETRY-ROADMAP.md)). |
| **10-Second Install & 1-Tap Wi-Fi OTA** | Official **Universal Zero-OEM APK** (0 bytes of proprietary Honda/Acura binaries, no JDK/SDK download). Plug in a laptop **once** — every future vehicle & phone update installs in 1 tap from your phone over Wi-Fi. |
| **Safe & Reversible** | Zero root, zero factory firmware edits, reverse camera & Bluetooth calls stay stock, and **2-tap Clean Uninstall (Dealer Mode)** returns the car cleanly to stock anytime. |

---

## Easy 3-Step Install (Windows — No Tech Skills Needed)

> 📖 **First time? Want a full zero-jargon walkthrough?** Read the **[Beginner Setup & Daily Use Guide](docs/BEGINNER-SETUP-GUIDE.md)**.  
> 📸 **Want photos of every Acura menu?** See the community **[Illustrated Head Unit Guide](https://github.com/bustinjon/RDX-ReverseEngineering-public/wiki/Head-Unit)** by `@jefflikesbagels`.

### Step 1 — Put Your Acura in ADB Mode (30 Seconds, Parked)
Park the car, turn ignition **ON**, and **unplug your phone**. On your Acura console:
1. Press and **HOLD three buttons at once:** **`Back` + `Home` + `Side-Panel`** (the physical right-hand sideview button) until the hidden Diagnostics menu opens.
2. Select the **bottom option** (*Detail Information & Setting*).
3. Press and **HOLD `Back` + `Home` + `Side-Panel` again**.
4. Select **`USB Mode`** (top-left) and switch **`CARPLAY` → `ADB`**.

### Step 2 — Plug In & Double-Click `install-hackura-launcher.cmd`
> **Important:** Double-click **`install-hackura-launcher.cmd`** *(do **not** double-click `.ps1` — Windows opens `.ps1` in Notepad)*. No Admin rights and no PowerShell commands needed.

1. Open the latest version in [**Releases**](https://github.com/yeskoldj/Hackura-Precision-Launcher/releases/latest), download **`Source code (zip)`** under *Assets* and extract it (e.g., to `C:\Hackura`). It includes the installer and both apps. *(The two `.apk` files are for updates, they do not include the installer.)*
2. Connect your laptop with a **USB data cable** to the **center-console Android Auto / CarPlay USB port** and tap **Allow** on the car's RSA prompt if shown.
3. Double-click **`install-hackura-launcher.cmd`**:
   - **Stage 1 (~10 seconds):** Runs `Check → Compat → StageUniversal → Install` on your Acura automatically.
   - **Stage 2 (Phone):** Unplug the laptop from the car, connect your Android phone (with USB Debugging ON), unlock it, and tap **Allow**. If the phone isn't ready, press **`[R]` Retry**, **`[S]` Skip**, or **`[C]` Cancel** — Stage 1 (your car) is **never** reinstalled.

### Step 3 — Power-Cycle Your Car & One-Time Settings
1. Unplug your laptop and **turn the vehicle completely OFF and back ON**.  
   *(Power-cycling automatically exits ADB and restores **CarPlay / Android Auto** USB mode — no manual switch back needed.)*
2. When Acura's *"Non-authorized app"* popup appears on boot, tap **Dismiss** *(never tap "Remove all")*.
3. In Acura settings, disable factory Android Auto for your phone: **Settings → Connections → Android Auto → [Your Phone] → Disable** *(do not disable Android Auto on your phone)*.
4. On your Android phone, set **Settings → Apps → Hackura Launcher → Battery → Unrestricted**.

> ### ⚠️ IMPORTANT — Prevent Factory Acura OTA Updates from Breaking Hackura
> 1. On your Acura screen, open **Home → System Updates → MENU → Auto Download** and turn **Auto Download OFF / Disallow** for every saved Wi-Fi network (home Wi-Fi and phone hotspot).
> 2. Acura's cellular TCU module has no permanent "master off" toggle for checking updates, so a notification may still appear — **Acura does not force-install firmware silently without your confirmation**. Always **postpone / decline** *"Install Now"* or *"Install while Vehicle OFF"* prompts while Hackura is installed.
> 3. If you ever decide to install a factory Acura OTA update later, **uninstall Hackura first** (Dealer Mode or laptop Uninstall), apply the Acura update on a stock head unit, then run `Compat` before reinstalling.

---

## How to Open Every Menu in Your Car

| What you want to do | Exact action in your Acura |
|---|---|
| **Open Precision Launcher directly (even with no phone connected)** | Tap the **Hackura** icon on the Acura Home screen (or swipe to *All Apps* → hold **Hackura** to place it on Home). |
| **Open Cockpit Menu** *(Themes, Clocks, Text Size, Cluster MID, Split Screen, IP, Updates)* | Tap **`Cockpit Menu`** (bottom-left of Precision Launcher). |
| **Open Hackura Settings** *(Wireless AA, Buttons, Phone & Devices, Dealer Mode)* | Tap **`Cockpit Menu → System → Hackura Settings`** (under *About*) — **or press & hold the physical Side-Panel button** while parked. |
| **Open Sport Cockpit View** *(G-Meter, Speed, Sport MID)* | Tap **`Sport View`** (top-right of Precision Launcher) or **`Cockpit Menu → Cluster & Sport → Open Sport View`**. |
| **Switch between AA, Car App, Split Screen & Launcher** | **Single-press the physical Side-Panel button** to cycle: `Android Auto → Open App → Split Screen → Precision Launcher`. |
| **Scroll lists / pages smoothly** | Slide along the **right-edge touchpad scroll strip** (works in Android Auto, Launcher, Settings, and Car Apps). |
| **In a Car Video App (YouTube, Plex, etc.)** | Short **Back** = browser back · Hold **Back** = return to Launcher (app stays warm in RAM) · Top **`••• Menu`** pill = floating HUD (`←`, `→`, `↻`, `Home`, `Keys`, `Voice`, `Map`, `✕`, `Launcher`). |

---

## Connection Setup (Choose Your Style)

### Do I need Mobile Hotspot?

Bluetooth can wake Hands-Free Standby. The phone app still needs a local network path to the car for Standby, app projection, vehicle updates and vehicle diagnostics. Android Auto can work while this separate link is unavailable.

| Your setup | When to use the phone hotspot |
| --- | --- |
| Built-in Hackura Wireless AA | Leave it **off**. Bluetooth starts the connection and Wi-Fi Direct carries data. Keep phone Wi-Fi on. |
| USB cable or wireless adapter (dongle) | Turn it **on** and join it from the car. The cable or adapter only carries Android Auto. With an adapter, the phone must support Wi-Fi and hotspot at the same time. |

While parked, open **Connection Doctor** and choose your setup. If using Mobile Hotspot, enable it on the phone and join that network from the car’s **Wi-Fi settings**. The Acura AT&T hotspot is a different feature. Check for the car in the phone’s connected-device list. Retry the scan after changing networks. If discovery fails, compare the saved address with **Cockpit Menu → System → Connectivity**. A saved Bluetooth device or a local phone address alone does not confirm a vehicle connection.

### Setup A — Recommended: Wireless AA USB Dongle + Phone Hotspot (Drop-Free Audio)
Best for SmartBox, OpenBox, AAWireless, or Carlinkit users (eliminates built-in Wireless AA audio stutter):
1. On the car (**`Cockpit Menu → System → Hackura Settings`**):
   - Open **Phone & devices** → set your phone as **Main phone** → tap it to set **`USB Only`**.
   - On the main screen, turn **`Wireless Android Auto` OFF** and **`Stuck-screen protection` OFF**.
2. Plug your wireless dongle into the car's AA USB port and pair your phone to it.
3. On your phone: turn **Mobile Hotspot ON** with **Wi-Fi Sharing ON** *(tip: automate with Samsung Modes & Routines)* and join the Acura head unit's Wi-Fi to your hotspot once.
4. Check the car's IP in **`Cockpit Menu → System`** (*Connectivity*), then on your phone open **Hackura Launcher → `⚙ Settings (Name, Animation & IP)` → `Find vehicle on Wi-Fi` → `Save`** → tap **`Link Car BT`** (`HandsFreeLink`) → tap **`▶ Connect Hands-Free Standby (Precision Launcher)`**.

### Setup B — Wired USB Android Auto + Phone Hotspot (No Dongle, Any Android Phone)
Works on any Android phone (no *Wi-Fi Sharing* required):
1. On the car (**`Cockpit Menu → System → Hackura Settings`**): set your phone to **`USB Only`** and turn **`Wireless Android Auto` OFF**.
2. Plug your phone into the car's center-console AA USB port with a data cable.
3. Turn **Mobile Hotspot ON** and join the Acura head unit's Wi-Fi to it once.
4. In **Hackura Launcher**: **`⚙ Settings (Name, Animation & IP)` → `Find vehicle on Wi-Fi` → `Save`** → **`Link Car BT`** (`HandsFreeLink`) → **`▶ Connect Hands-Free Standby (Precision Launcher)`**.

### Setup C — Built-In Hackura Wireless AA (No Dongle, No Hotspot)
1. On the car (**`Cockpit Menu → System → Hackura Settings`**): turn **`Wireless Android Auto` ON**.
2. Pair Bluetooth (`HandsFreeLink`), leave phone Wi-Fi **ON** and turn **Mobile Hotspot OFF** (running both can make Android Auto choppy).
3. In **Hackura Launcher**: confirm **`Receiver IPv4`** is **`192.168.49.1`** / port **`5299`**, tap **`Link Car BT`** (`HandsFreeLink`), and tap **`▶ Connect Hands-Free Standby (Precision Launcher)`**.

---

## Updating Later (No Laptop Needed)

Updating preserves **all settings, themes, clocks, wallpapers, profiles, and phone pairings**.

- **Phone App (`Hackura Launcher`):** Open **Hackura Launcher → Updates → Check for updates** (1-tap self-update from GitHub Releases).
- **Update the phone first, then the vehicle.** Install the vehicle update while parked.
- **The project will move to `HackuraProject/hackura`.** Update to **v5.6.30 or newer** before the move. Older phone apps only accept updates from the current address and would need one manual install afterwards.
- **Vehicle over Wi-Fi (`mirror35+`):** **Hackura Launcher** automatically detects new `HackuraVehicle-mirrorXX.apk` releases on GitHub. Tap **`Download & Update Vehicle to mirrorXX (Wi-Fi)`** while connected in Standby, then confirm **Install** on your Acura screen in **`Cockpit Menu → System → Updates`** (while parked).
- **Upgrading from legacy `owner-key` builds (`mirror16`–`mirror34`):** Run `install-hackura-launcher.cmd vehicle` (Windows) or `./install-hackura-launcher.sh vehicle` (Linux) once — the installer lets you switch once to Universal Zero-OEM (recommended for 1-tap Wi-Fi OTA forever) or keep your legacy `owner-key` in-place.

---

## Quick Troubleshooting

| What you see | What to do |
|---|---|
| **Windows: `PSSecurityException` or `.ps1` opens in Notepad** | Double-click **`install-hackura-launcher.cmd`** instead of `.ps1` (process-scoped policy, no Admin needed). If a corporate Group Policy blocks unsigned scripts even via `.cmd`, use a personal PC without enforced GPO. |
| **Phone not detected / `unauthorized` / `offline` during Stage 2** | The installer pauses with `[R] Retry`, `[S] Skip`, and `[C] Cancel` without reinstalling the car. Unplug the car first, use a USB **data** cable, enable USB debugging, unlock the phone, tap **Allow**, and press `R`. |
| **`adb` shows `unauthorized` or car not found** | Re-enter ADB mode with the **3-button combo** (`Back + Home + Side-Panel` → bottom option → hold all 3 again → `USB Mode` → `ADB`), use the center-console AA/CarPlay port with a data cable, and tap **Allow** on the car screen. |
| **PC does not see the car at all (ADB mode is on, no device listed)** | Try another USB **data** cable and another USB port first. If it still does not appear, do not keep buying cables: use a basic USB hub between the two (**PC → hub → cable → car**). It has worked for several owners without changing computers. |
| **`Compat` did not match** | Do **not** force-install. Open an issue with the saved report from `rdx-kit/installer/reports/`. |
| **Phone won't connect (`No route to host` / VPN / Tailscale)** | Confirm the car is connected to your hotspot and verify the IP in **`Cockpit Menu → System`** (*Connectivity*). With Tailscale/VPN, enable **Allow LAN access** or exclude **Hackura Launcher** in Split Tunneling. |
| **Wireless AA is choppy or laggy** | **Setup C** (built-in Wireless AA): turn the phone's **Mobile Hotspot OFF** and keep Wi-Fi **ON**, connected to the car's `DIRECT-…` network. The hotspot can compete with that connection. **Setups A and B:** keep the hotspot **ON**, Hackura Launcher uses it to reach the car. |
| **Audio stutters on built-in Wireless AA** | Known head-unit Wireless AA quirk — switch to **Setup A** (wireless dongle + `USB Only` + hotspot) or **Setup B** (wired USB + hotspot) for drop-free audio. |
| **Returning to stock / dealership visit** | Open **`Cockpit Menu → System → Hackura Settings → Developer → Clean Uninstall (Dealer Mode)`** (2-tap confirm, no laptop needed) — or run `install-hackura-launcher.cmd vehicle-menu` → **Uninstall**. |

---

## Supported Vehicles & Requirements

- **Confirmed Vehicles:** **Acura RDX (2019–2021)** *(US `incremental 14` & Canada `incremental 168`)* and **Acura TLX (2021–2023)** matching a verified `Compat` profile on the Gen1 `DENSO gen1CBD_HS` head unit (Android 5.1.1, 1920×720).
- **Phone:** Stock **Android 10+ (API 29+)**, **no root required** (**Android 12+** recommended for hands-free Bluetooth auto-connect).
- **PC (First-Time Setup Only):** Windows 10/11 or Linux x86_64 + a USB **data** cable.

---

## For Technical Users, Linux, CLI & Developers

<details>
<summary><strong>Windows CLI Commands, Linux Installer, Daily Power-User Features &amp; Host Verification Tests</strong></summary>

### Windows CLI (`install-hackura-launcher.cmd` / PowerShell 5.1 & 7+)
```bat
install-hackura-launcher.cmd auto           :: Full guided install (Vehicle -> Phone)
install-hackura-launcher.cmd vehicle        :: Vehicle only (Check -> Compat -> StageUniversal -> Install)
install-hackura-launcher.cmd phone          :: Phone APK only (with ADB recovery)
install-hackura-launcher.cmd vehicle-menu   :: Check / Compat / SaveLogs / Devices / Uninstall
```
*(Direct PowerShell: `powershell -NoProfile -ExecutionPolicy Bypass -File .\install-hackura-launcher.ps1 auto`. Diagnostic logs are saved under `rdx-kit\installer\logs\`. Authenticode code signing is planned as a future distribution improvement.)*

### Linux (`bash` x86_64)
```bash
chmod +x install-hackura-launcher.sh
./install-hackura-launcher.sh auto          # Also: vehicle | phone | setup | vehicle-menu
```
*(If `adb` shows `no permissions` on Linux, install `android-udev` rules and run `sudo udevadm control --reload-rules && sudo udevadm trigger`.)*

### Power-User Phone Features
- **On-Phone Sign-In (`App Accounts`):** Sign in to YouTube, Plex, Spotify, Netflix, or Crunchyroll on your phone keyboard/password manager; cookies sync automatically to the car browser.
- **1-Tap Voice Search & Audio Sync:** Tap **Voice** (phone or car HUD) to search inside whichever app is open on screen. Adjust **Audio sync** live (default `180 ms`) if video and Bluetooth/AA audio drift.
- **Custom Wallpaper:** Tap **`Cockpit Menu → Appearance → Receive Photo`** on the car (2-minute window), then **Choose wallpaper → Send photo** on your phone.
- **Mode 2 (Screen Mirror Fallback):** Expand *Advanced & Native App Fallback* for native-only or strict Widevine L1 apps; enable *Hackura Launcher Touch Control* in Android Accessibility once.
- **Community Diagnostics (optional, off by default):** on your phone open **Hackura Launcher → Drive tab → Community Diagnostics → Share diagnostics → Accept**, then connect **Hands-Free Standby**. It is working when the card says *Recording · Latest report sent*. Nothing to turn on in the car. It sends a small numeric summary that helps find freezes, audio cuts and disconnects. If you accept **Send logs automatically**, your phone also sends filtered technical logs from the car. Never which app or song, and no VIN, location or messages. Stop or delete it anytime. Details: [`community/README.md`](community/README.md).
- **Sleep Screen:** a Quick Action that turns the Hackura home screen black. Tap or press Back to wake it.

### Legacy `owner-key` Upgrade Note (`mirror26`–`mirror31`)
If upgrading from an older per-owner build gives `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, copy your old `rdx-kit/owner-key/` (`owner-signing.p12` + `owner-signing.pass`) into `%LOCALAPPDATA%\Hackura\owner-key\` (Windows) or `~/.config/hackura/owner-key/` (Linux/macOS), then run `vehicle`. **Never share or commit private signing keys.**

### Host Verification Suite (JDK 17, `pwsh` and Node.js)
```bash
for t in tests/test-*.py; do python3 "$t" || echo "FAILED: $t"; done
```
*(Signing checks need the maintainer's private release key, which is never in this repository.)*

</details>

---

## Support the Project

Hackura Precision Launcher is free and open-source — donations are completely **optional**. If the project has been useful to you, optional contributions primarily help cover research hardware (OBD-II and diagnostic adapters, test cables, wireless dongles), test devices, and ongoing development expenses.

| Developer | Focus | Support |
|---|---|---|
| **Ysk** (`@yeskoldj`) | Precision Launcher, `Hackura Launcher` Android app, Sport Cockpit, Wi-Fi OTA & installers | [![Support Ysk on Ko-fi](https://img.shields.io/badge/Ko--fi-Support%20Ysk-FF5E5B?style=flat-square&logo=ko-fi&logoColor=white)](https://ko-fi.com/yeskoldj) |
| **Jono** (`@bustinjon`) | Core Hackura Android Auto engine, Acura reverse engineering, compatibility profiles & builder | [![Support Jono on Ko-fi](https://img.shields.io/badge/Ko--fi-Support%20Jono-FF5E5B?style=flat-square&logo=ko-fi&logoColor=white)](https://ko-fi.com/bustinjon) |

---

## Credits & License

- **Core Hackura & Acura Reverse Engineering:** **[Jono (`@bustinjon`)](https://github.com/bustinjon/RDX-ReverseEngineering-public)** — full credit for Hackura's Android Auto engine, compatibility profiles, and vehicle builder. See [`NOTICE.md`](NOTICE.md).
- **Precision Launcher, `Hackura Launcher` Android App, Sport Cockpit & Installers:** **Yeremi Rosa / Ysk (`@yeskoldj`)**.
- **Illustrated Head Unit Wiki Guide:** **[@jefflikesbagels](https://github.com/jefflikesbagels)**.
- **Community Feature Ideas & Testing:** Thank you to Jono and the Acura RDX / TLX community for testing, firmware reports, and feature suggestions.
- **License:** Original components (`phone-app/`, Precision Launcher UI extensions, and CLI wrappers) are licensed under the **MIT License** ([`LICENSE`](LICENSE)). No proprietary Honda/Acura binaries or keys are distributed in this repository.

> **SAFETY & OPERATOR RESPONSIBILITY DISCLAIMER:**  
> This open-source software is designed for **parked use and passenger entertainment only**. Never watch video or interact with distracting screens while driving, and always obey all local, state, and national traffic laws. By installing, accepting the in-app notice, or using this software, the **vehicle owner and operator assume 100% sole responsibility** for vehicle operation and for how this software is used in the vehicle — **including by any family member, friend, guest, or other driver**. This software is provided **"AS IS"** without warranty of any kind; the developers assume zero liability for any accident, injury, citation, or damage.
