# Hackura Precision Launcher — Consolidated Development Roadmap

This document tracks shipped releases, active roadmap milestones, known issues, and community testing priorities for **Hackura Precision Launcher** (Acura RDX 2019–2021 & TLX 2021–2023, DENSO `gen1CBD_HS`, Android 5.1.1 API 22).

## Release & Community Testing Workflow
- **Official Releases (`GitHub Releases` + 1-Tap Wi-Fi OTA):** Published automatically once all host regression suites, API 22 checks, APK builds, and production signing verification pass.
- **Hotfixes:** Confirmed community bugs are addressed rapidly through incremental hotfix releases without breaking settings persistence or OTA continuity.
- **Compatibility Policy:** Every firmware profile in `rdx-kit/installer/compat-profiles.json` is explicit (no wildcards). Canadian RDX `incremental 168` is verified for vehicle install & OTA continuity; full long-term community telemetry continues to be monitored.
- **Safeguards:** Zero new global parked-only restrictions on existing supported features; existing OEM priority interfaces (reverse camera, OEM warnings, Diagnostics combo) and the operator responsibility notice are always preserved.

---

## Shipped & Completed

### `v5.6.30-mirror55`
- **Reliability:** Android Auto startup black screen, session closing that keeps the car screen responsive, steadier phone link and no stuck touches or buttons.
- **Cluster:** empty distance in Now Playing `Media Only` instead of `0.0 km` (awaiting community confirmation), and fewer redraws in Sport View and the MID.
- **Sleep Screen** quick action and optional **Community Diagnostics** (one tap, no codes, off by default).
- **Bridge release:** the phone app accepts updates from both the current address and `HackuraProject/hackura`.

### `v5.6.26` to `v5.6.29-mirror54`
- 3D Welcome Car Studio with Acura paint names and codes, built-in Wireless AA anti-freeze hardening, Feature Tour and Quick Actions freeze fix, OEM seat and climate popup yield, Continuous Diagnostic Recording with ZIP export. See [CHANGELOG.md](CHANGELOG.md).

### `v5.6.25-mirror52`
- **Startup USB Permission Reliability Fix (`mirror52`):** Fixes the recurring `UsbConfirmActivity` startup popup with boot-time scan, two-phase verified Use-by-Default checkbox commit (`usb_device_manager.xml` persistence), overlay yield & Welcome deferral for focus-free manual confirmation, duplicate `requestPermission` suppression, and post-OTA accessibility re-bind (`versionCode 52` preserves clean OTA continuity over reserved private builds `50`/`51`).
- **Precision 4-Tab Phone App Redesign (`v5.6.25`):** Thumb-zone bottom navigation (`Drive / Cockpit / Apps / Settings`), Progressive Welcome Car Studio (Model → model-specific OEM paint swatches → Animation + live studio preview), Contextual Update Hierarchy (Phone Step 1 → Vehicle Step 2, calm compact state when current), non-clipping category tabs, consistent toggles, and progressive disclosure for advanced/network controls.

### `v5.6.24-mirror49`
- **OEM IDS Individual Settings & Dynamic Mode Smoothness:** Holding the physical Acura IDS button temporarily yields Hackura (`com.honda.ids.PersonalIDSActivity`) without stopping Android Auto, media, Standby, or Split Screen, and auto-restores on close (canceling on physical Home); debounces `VehicleIDSDialog` accessibility IPC (`450ms`) and pauses 1Hz clock redraws (`3.2s`) during Dynamic Mode animations.
- **Wireless AA Layout & Profiles Freeze Fix:** Eliminates hidden `1920×720` Android Auto `TextureView` GPU overdraw behind fullscreen Launcher/Menu/Tour, replaces `CoachTourOverlayView` `drawRoundRect` `PathCache` allocations with axis-aligned `drawRect` borders + `LAYER_TYPE_NONE`, defers `What's New → Show me` mount, and hoists preview `Typeface.create()` out of `onDraw()`.

### `v5.6.23-mirror48` & `v5.6.22-mirror48`
- **Optional Instant Release Push (Firebase Spark + GitHub OIDC):** Phone-only FCM HTTP v1 notifications with zero permanent keys, user toggle under `Settings → Updates & Notifications`, and shared `notified_key` deduplication alongside the 2-hour OTA polling fallback.
- **Independent Ignition-Based Cinematic Welcome:** Decoupled `WelcomeLayer` plays once per genuine ignition cycle across wired AA, wireless AA, dongles, Bluetooth-only, or zero-phone cold boots without interrupting AA setup; first-time installs default to a vehicle-neutral Hackura Precision intro until an Acura model & color is chosen.

### `v5.6.21-mirror47` / `v5.6.20-mirror46` / `v5.6.19-mirror45` / `v5.6.18-mirror44` / `v5.6.17-mirror43`
- **Native Sport Performance Timers & Linux/macOS Parity (`mirror47`):** Real GPS `0–30`, `0–60`/`0–100`, `1/8 mi`, `1/4 mi` + trap, `60–0` braking, directional Peak G Hold (Lat/Accel/Brake), selectable Volume HUD styles, theme-synced Now Playing progress bar, Full Tour SGX544 4-rect scrim fix, Wi-Fi OTA busy-lock/ETag hardening, and `install-hackura-launcher.sh` parity.
- **Auto-Pause Wireless AA for Vehicle OTA (`mirror46`):** Automatically toggles Hackura Wireless AA OFF when tapping Install and restores it after completion.
- **Now Playing MID v2.1 & Phone Update UX (`mirror43–45`):** Enlarged `98×98` / `72×72` + giant speed layouts, clean 3.5s Song ↔ Artist top-line alternation, live phone self-update percentage, and 3–5s Android installer wait guard.

### `v5.6.16-mirror42`
- **Now Playing MID (Suggested by Jono):** Selectable native `120×120` Acura speedometer MID mode under `Cockpit Menu → Cluster & Sport → Now Playing MID` with three display options (**Media Only**, **Media + Speed**, and **Media + Road Info** with verified OEM speed limit when available), live album artwork, song title, artist, playback progress bar, Car Browser artwork extraction (Spotify, YouTube, YT Music, Plex) alongside Android Auto media, active theme & IDS Drive Mode sync, automatic navigation priority & restoration, anti-flicker change-signature throttling, and independent per-driver persistence.

### `v5.6.15-mirror41`
- **Theme-Synced Precision Volume HUD & Unified Cockpit Flow:** Razor-sharp obsidian glass Volume HUD with Canvas vector speaker waves, recessed precision track, live theme/IDS gradient bar, unified theme accents across toasts/Day-Night popup/cursor/Split Screen seam, Android 5.1.1 emulator-verified UI fixes, and Android 15/16 / Samsung Galaxy S26 Ultra in-app updater hardening.

### `v5.6.14-mirror40` / `v5.6.13` / `v5.6.12-mirror39`
- **1-Tap YouTube Touchpad Stabilization & OLED Phone Redesign:** Steady Cursor click stabilization (0% dropped clicks across 1,000 taps), full obsidian OLED phone UI replacing legacy gray Android controls, Quick Actions Layout Preset crash hotfix with self-healing recovery, solitary Side-Panel button capture blocking Acura's OEM 30% sidebar, and default Hybrid Quick Switcher.

### `v5.6.11` (Phone-Only True-3D Color Expansion — Compatible with `mirror21+` / `mirror38`)
- **Full 5-Color True-3D OEM Lineup (10 Signed `HKW1` Packs Total):** Added **Apex Blue Pearl**, **Platinum White Pearl**, and **Liquid Carbon Metallic** alongside **Majestic Black Pearl** and **Performance Red Pearl** for both **Acura RDX** (with 20" Type S Y-spoke sport rims & red Brembo calipers) and **Acura TLX Type S** — streams over Wi-Fi without requiring a vehicle APK update.

### `v5.6.10-mirror38`
- **Quick Actions Drawer:** Customizable 1-tap shortcuts accessible from the cockpit header (`⚡ Quick Actions`) for Connectivity/Reconnect, Layout Presets, Quick Switcher, Brightness (100% / 80% / 60%), Smart Resume toggle, Driver Profile switch, and Vehicle Updates (customizable ON/OFF in `Cockpit Menu → Controls`).
- **Cockpit Layout Presets:** 1-tap `Minimal` (4 large adaptive panels + clean idle widget), `Standard` (6 adaptive panels + Quick Drive), `Full` (4×2 classic all apps), and automatic `Custom` detection — persisted per driver profile in `Cockpit Menu → Home & Layout`.
- **Smart Resume:** Pure-Java session continuity engine (`SmartResumeLogic`) that safely restores your last compatible Car App, Split Screen, or Android Auto session when Standby reconnects (12-hour staleness guard, zero reload on already-active apps, graceful fallback when AA or phone is unavailable).

### `v5.6.9-mirror37`
- **Interactive Feature Tour (Coach Marks — Vehicle & Phone):** Category-aware spotlight tips focused on recent flagship features (`Controls & Switching`, `Layout & Profiles`, `Updates & Cockpit` on vehicle; `Smart Connectivity`, `Smart Updates`, `Personalization` on phone) with both **`Skip category`** and **`Skip all`** controls, parked-only vehicle auto-show (zero collision with `What's New`), `Show me (Tour)` button inside `What's New`, and per-category replay in `Cockpit Menu → System → Interactive Feature Tour` and `Phone App → Updates`.
- **True-3D Cinematic Welcome Packs (RDX & TLX Type S):** Real 3D Blender Cycles renders (1920×720, 30 fps, H.264 Main L4.0 `< 2 MB`, signed `HKW1`) for **Acura RDX** (upgraded with 20" Type S Y-spoke sport rims & red Brembo calipers) and **Acura TLX Type S** in **Performance Red Pearl** and **Majestic Black Pearl**, featuring Sport+ 145° studio orbits, optical Jewel Eye & Dragon Tail/Chicane bloom, motivated floor beam spill, micro-textured soundstage floor, and controlled physical motion blur. Also upgrades the vehicle's built-in default RDX welcome animation.

### `v5.6.8-mirror36`
- **Adaptive App Panel Layout:** Fixed (4×2 default) & Adaptive (0, 1, 2, 3, 4, 5, 6, >6 paginated) layouts with individual ON/OFF visibility toggles, clean 0-app empty state, Restore Default, and Cockpit Menu Live Preview.
- **Quick Switcher (Alt+Tab):** Configurable Side Panel Button (`Direct Cycle`, `Quick Switcher`, `Hybrid` short-cycle + ~0.7s hold), dynamic deduplicated sessions (AA, Launcher, active Split Screen, up to 4 Warm Standby apps), Direct & Trackpad support, Back dismiss, configurable timeout, and Live Preview.
- **Redesigned What's New:** Shared versioned schema (`shared/release-notes.json`) across vehicle & phone with concise feature cards, control/gesture highlights, exact navigation paths, parked-only vehicle auto-show, and separate Technical Changelog.
- **Smart Connectivity & Connection Doctor:** Automatic UDP Wi-Fi/Hotspot vehicle discovery & stale-IP recovery in Standby, plus 1-tap Connection Doctor (Bluetooth, Wi-Fi/Hotspot, VPN check, TCP 5299 probe, Battery Unrestricted check).
- **Smart Update Center:** 24h `JobScheduler` automatic update checks, non-spam native mobile notifications (clearly indicating phone/vehicle/combined updates), vehicle header update pill, accurate up-to-date status, and Developer/Tester-gated manual APK sideload.
- **Multi-Driver Profiles (Up to 3 Drivers):** Automatic driver recognition via per-phone `driverId` + manual profile switching in `Cockpit Menu → Home & Layout → Driver`, isolated per-driver config/theme/wallpaper/layout/apps, plus [docs/MULTI-DRIVER-GUIDE.md](docs/MULTI-DRIVER-GUIDE.md).

### `v5.6.7-mirror35` & Earlier
- Universal Zero-OEM Vehicle APK (`OemAssetLoader`, zero bundled OEM binaries), 1-Tap GitHub Phone-to-Car Wi-Fi OTA, Canadian RDX `inc168` profile, Windows 1-click `.cmd` installer with PS 5.1/7+ ADB recovery and live interactive Step 4 prompts, Fullscreen 6-Category Cockpit Menu, Native Sport Cockpit & 120×120 OEM Cluster MID gauges, Trackpad mode & right-edge scroll, Split Screen (Coolwalk + AA 18.3 Cielo + Light Mode).

---

## Upcoming Coordinated Releases

### Move to the Shared Project (`HackuraProject/hackura`)
1. Publish `v5.6.30`, which accepts both addresses.
2. Give the community time to update.
3. Allow the new repository to send release notifications.
4. Transfer this repository, keeping the same signing key. The old repository name must never be reused.
5. Bring in Jono's `RDX-ReverseEngineering-public` history with full credit.
6. Publish a small release from the new address to confirm updates and notifications.

### Next Milestone — Native `$0` Sport Cockpit & Cluster MID Expansion
*Strict rule: never display estimated or unsupported values as genuine OEM data.*
- **Visual Speed Limit & Route Weather:** Expanded native speed-limit sign rendering in the 120×120 MID (from verified OEM nav info) + phone-synced exterior weather widget for Launcher & MID top line.
- **Native Climate & Additional OEM Investigation:** Audit remaining unprotected Honda/Acura broadcasts (`com.honda.auto.*`) on `gen1CBD_HS` for genuine read-only climate/vehicle state.

### Research — Bluetooth OBD-II Integration
*First read-only test done on a 2021 RDX with a low-cost Bluetooth LE adapter. No release date. Findings: [docs/CLUSTER-TELEMETRY-ROADMAP.md](docs/CLUSTER-TELEMETRY-ROADMAP.md).*
- Target architecture: read-only ELM327 / OBDLink Bluetooth provider feeding the existing `TelemetryBus` (RPM, shift indicator, Turbo Boost PSI for 2.0T/3.0T, Coolant/Oil/IAT temperatures, battery voltage, throttle %, read-only DTC viewer in Sport View).

---

## Known Issues & Limitations
- **Choppy built-in Wireless AA with the phone hotspot on:** a community member reported it was smooth again after the hotspot stopped competing with the car's Wi-Fi. Turn the hotspot off in Setup C only.
- **Android Auto session that never finishes closing:** Hackura will not open a second one on top. Restart the head unit if Android Auto does not reconnect.
- **Legacy `owner-key` → Universal Zero-OEM Migration:** Cars running pre-`mirror35` per-owner signed builds require one final USB laptop install (press `Y` at Step 3/4) to switch signing certificates; all subsequent releases update over Wi-Fi OTA with 1 tap.
- **Single-Touch Hardware Pad:** The Acura True Touchpad Interface reports a single contact point; multi-touch gestures are unsupported by hardware.
- **Factory Acura OTA:** Owners must disable Acura factory Auto Download (`System Updates → MENU → Auto Download OFF`) to prevent OEM updates from modifying `/system`.
