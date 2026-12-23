# Third-Party Attribution & Notice

## Core Hackura Engine
The core Hackura Android Auto engine, compatibility profiles, and Acura RDX/TLX
vehicle build pipeline located under `rdx-kit/` are created and maintained by
**bustinjon**:

- Upstream repository: https://github.com/bustinjon/RDX-ReverseEngineering-public
- Support upstream development: https://ko-fi.com/bustinjon

Included with the upstream author's permission. All credit for making full-screen
Android Auto possible on Acura RDX (2019–2021) and TLX (2021–2023) belongs to
**bustinjon**.

## Original Extensions (MIT Licensed)
The Precision Cockpit Launcher UI (`CarLauncherView`, `CockpitDial`, `CockpitLogic`,
`MirrorReceiver`, `WallpaperGrant`, `WallpaperStore`), the standalone no-root Android
companion app (`phone-app/` — **Hackura Launcher**), and the Linux/Windows PowerShell
CLI wrappers (`install-hackura-launcher.sh`, `install-hackura-launcher.ps1`) are
authored by **Yeremi Rosa (`@yeskoldj`)** and licensed under the MIT License (see `LICENSE`).

## Welcome Animation Clips
The clips in `rdx-kit/app-source/usb-helper/res/raw/` are not covered by the MIT License:
- `welcome_rdx_*.mp4`: based on "2019 Acura RDX front 1.5.18" by Kevauto, Wikimedia Commons,
  https://commons.wikimedia.org/wiki/File:2019_Acura_RDX_front_1.5.18.jpg, CC BY-SA 4.0
  (https://creativecommons.org/licenses/by-sa/4.0/). Modified: relit in 3D, black trim, red calipers and
  Type S style badges added. Shared under the same license.
Acura, RDX, TLX and Type S are trademarks of Honda Motor Co. This project is not affiliated with Honda or Acura.

## Proprietary Vehicle Files
This repository does **not** distribute any proprietary Honda/Acura binaries,
signing keys, credentials, or extracted vehicle files (`libautoreceiver_jni.so`,
`platform.creds`, `owner-key`). Users build the vehicle APK locally from their
own head unit using the guarded installer.
