# Changelog

All notable changes to **Hackura Precision Launcher** (vehicle) and **Hackura Launcher** (Android phone) are documented here.

**What each version asks you to update**

| Version | Phone app | Vehicle |
|---|---|---|
| **5.2** | Update from the app | Nothing to do if you have mirror22 |
| **4.7** | Update from the app | **Yes: mirror22**, with a computer |
| **4.6** | Update from the app | Nothing to do |
| **4.5** | Update from the app | **Yes: mirror21**, with a computer |
| **4.0** | First version | **Yes: mirror16**, with a computer |

The phone app keeps working with an older vehicle version. It tells you which one your car has and what is missing.

## [Phone 5.2] - 2026-12-24 - phone app only

The vehicle stays on **mirror22**. If yours is older, update it to get everything listed here.

### Added
- **Phone:** new welcome animations, **Acura RDX** and **Acura TLX**, both in Type S style, in *Settings*. The phone sends your car to the vehicle once (mirror21 or newer) and it shows on the next start. The new RDX replaces the first one by itself.
- **Phone:** *What's new* keeps every version and says which ones need a vehicle update. A first install also shows everything the app can do.
- **Phone:** when the connected vehicle runs an older version, the app says so once and lists what does not work until you update it. It is also in the *Updates* card.

### Changed
- **Phone:** the Hackura logo in the welcome animation is sharp white on black, without glow.

### Fixed
- **Phone:** in Screen Mirror, the phone could stay on a dead connection for minutes after the car was turned off. It now notices within about 15 seconds.
- **Phone:** auto-connect declares the Android permissions to start from the background, so it is more reliable with the phone locked or the app closed.

## [Phone 4.7 / Vehicle mirror22] - 2026-12-23

### Added
- **Vehicle + Phone:** the side-panel button also goes to the video or app you left open: Android Auto, launcher, video. With nothing open it switches between Android Auto and the launcher, as before. Both apps must be updated.
- **Vehicle + Phone:** *What's new* appears once after an update. It is also in the phone's *Updates* card and in *Cockpit Menu → About*.

### Changed
- **Phone:** `Audio sync` starts at 180 ms instead of off. A value you already chose is kept.

### Fixed
- **Phone:** auto-connect with wireless Android Auto adapters. They drop Bluetooth seconds after connecting, and the app took that as the car being turned off.
- **Phone:** after the car was turned off and on, the app could stay on the old connection for minutes. It now notices within about 15 seconds and connects again.
- **Phone:** two Bluetooth events in a row could start two connections that replaced each other.
- **Vehicle:** message alerts start with a short audio reserve, to avoid crackling when they arrive over Wi-Fi.
- **Vehicle:** the welcome animation also plays when the head unit slept or turned its screen off instead of rebooting.
- **Windows installer:** `build-phone` now includes the app's assets.

## [Phone 4.6] - 2026-12-23

### Added
- **Phone:** the app has its own icon.

## [Phone 4.5 / Vehicle mirror21] - 2026-12-22

### Changed
- **Vehicle:** cleaner Sport look: graphite cards, one icon family, new default wallpaper (`Sport`), racing red `#FF0033`, blurred album art behind the music card, lighter Cockpit Menu. The default theme is now called *Racing Red* (vehicle and phone).
- **Vehicle:** with a song on, the clock moves up and the **Now Playing** card fills the rest of the panel: larger album art, title, artist and media buttons.

- **Vehicle + Phone:** one driver instead of three. The greeting uses the name saved in the connected phone; with no name it shows the greeting alone. The settings of the profile in use are kept.
- **Vehicle:** the touchpad cursor takes the color of the selected theme while pressed, instead of always blue (launcher and Screen Mirror).

### Added
- **Phone:** *Updates* card. The app checks GitHub once a day, or when you tap it, and updates itself without a laptop. Android accepts only an APK signed with the same key. The vehicle app still updates from the laptop.
- **Vehicle + phone:** new cars for the welcome animation can travel inside the phone app; the vehicle asks for the one it is missing, checks its signature and keeps it. No vehicle update needed for them (`tools/pack-welcome.py`). The phone shows the vehicle version.
- **Vehicle + Phone:** welcome animation with the car and your name, once per car start: *Precision* (3 s), *Sport* (5 s) or *Off*, with an Acura RDX in Type S style, in the phone's Settings. Any touch, touchpad move or button ends it; it is skipped more than 3 minutes after the start, because the launcher cannot know whether the car is moving. RDX clips: based on a photo by Kevauto, Wikimedia Commons, CC BY-SA 4.0, modified (Type S style trim added; Acura makes no RDX Type S) and shared under the same license.
- **Vehicle:** `Panel side` (`Left` / `Right`) in *Cockpit Menu → Appearance*, saved in the car.
- **Vehicle:** `Icon style` in *Cockpit Menu → App Manager*, saved in the car: `Sport` (black and white) or `Brand colors` (each app's own icon and card color).
- **Vehicle + phone:** with a car app on screen, the steering-wheel `next`, `previous` and `play/pause` buttons act on that video (YouTube, Shorts, YT Music, Spotify, Netflix) instead of the phone's music player. Both apps must be updated.
- **Vehicle + phone:** with a car app on screen, the talk button (when `Talk button press: Gemini` is on) starts a voice search inside that app. On YouTube it searches YouTube. The phone's microphone listens.
- **Phone:** `Audio sync` (0 to 1500 ms, off by default): the picture waits for the car's sound, which arrives later by Bluetooth or Android Auto. It changes live and applies only while a video plays; menus and maps are not delayed in the Car Browser. In Screen Mirror it applies while any sound plays.
- **Phone:** `Keep audio playing when I leave a car app` (on by default): going from YouTube to Android Auto or the launcher keeps the sound; the picture comes back with the app. It pauses when another car app opens or the vehicle disconnects.

### Fixed
- **Phone:** the Car Browser voice search now asks Android for the microphone; before, it could stay silent.
- **Vehicle:** a custom wallpaper (`Phone` or `File`) now comes back after the car is turned off and on.
- **Vehicle:** removed the menu glyph that Android 5.1 drew as an empty box on the `Cockpit Menu` button.

## [v4.0-mirror16] - 2026-12-20

### Added
- **Vehicle (`0.9-T400-mirror16`):**
  - Native `1920×720` Precision Cockpit Launcher for Acura RDX (2019–2021) & TLX (2021–2023).
  - 5 ambient procedural themes (*Type S Red*, *Midnight Blue*, *Emerald Carbon*, *Amber GT*, *Stealth Mono*) + custom phone wallpaper upload (`Receive photo`, 2-minute secure window per driver profile).
  - **7 cockpit clock designs:** `Minimal`, `Chrono`, `Sport`, `Stacked`, `Classic`, `GT Digital`, and `Tacho`.
  - **6 entrance animations:** `Instant`, `Fade`, `Glide`, `Zoom`, `Cascade`, and `Horizon`.
  - **4 left-panel idle widgets:** `Quick`, `Trip` (live Drive Time with Reset), `Status`, and `Clean`, plus automatic **Now Playing** card with album art and Canvas vector media controls (`|◀`, `▶/||`, `▶|`).
  - 8-section in-car **Cockpit Menu** (`Appearance`, `Clock`, `App Manager`, `Connectivity`, `Touchpad`, `Audio`, `Profiles`, `About`) and 3 independent driver profiles with custom names.
  - First-launch OEM-style **Safety & Operator Responsibility Notice** (`I Agree · Remember My Choice`).
- **Phone (`Hackura Launcher v4.0`, `versionCode=16`):**
  - Hands-Free **Mode 1** with **4-app warm Standby LRU pool** (~20 ms instant switch across YouTube, Plex, Spotify, Netflix, Browser without reloading) + 12-hour disk session resume.
  - **App Accounts** on-phone sign-in browser with live `✓ Signed in` detection (shared WebView cookies with the car) and clean per-app `Sign out`.
  - **1-Tap Smart Voice Search** that automatically searches inside whichever app is currently open on the car screen.
  - **Mode 2** Landscape Screen Mirror fallback for native-only phone apps.
  - Full support for both **Direct Wireless AA** (`192.168.49.1`) and **Aftermarket Wireless AA Dongles** (`USB Only` + Mobile Hotspot with Wi-Fi Sharing), plus automatic Tailscale/VPN LAN fallback.
- **Installers & Docs:**
  - Unified CLI installers for **Linux** (`install-hackura-launcher.sh`) and **Windows PowerShell 5.1/7+** (`install-hackura-launcher.ps1`).
  - Complete English documentation covering Direct AA, Dongle + Hotspot setup, Updates, Mode 2, and Troubleshooting.

### Fixed
- Immediate preemption of stale half-open TCP sockets in `MirrorReceiver` (eliminates up to 60 s reconnect stalls).
- Cached `LinearGradient`/`RadialGradient` shaders in `GlassCardView`, `CockpitDial`, and `RoundedArtView` for smooth 60 fps rendering on Android 5.1.
- Prevented `Stuck-screen protection` from closing Precision Launcher or Streaming when using `USB Only` with wireless dongles.
- Forced full-display bounds in `CarBrowserPresentation` on Samsung One UI and guaranteed fresh H.264 keyframes on resume.
