# Hackura Tester Kit (T400)

Thanks for helping test Hackura. This kit builds Hackura **from your own car** and installs it. Nothing in this kit is
tied to anyone else's vehicle - your build uses credentials pulled from *your* car, and they never leave your laptop.

**Please do your first run with the developer on a call/chat** - it has only been proven on one car so far.

Everything is done in **one window** - the Hackura Installer. You do not need to touch PowerShell.

## You need (install once)
- **Windows 10/11.** That's it for software - the installer uses the PowerShell that is already built into Windows.
- Your car **parked**, engine/accessory on, connected to the laptop by USB. (Phone not needed until the last step.)

**No toolchain to install by hand.** To build, Hackura needs a Java (JDK 17) and the Android build tools. The installer
first looks for ones you may already have (JAVA_HOME / Program Files / Android Studio's bundled JDK, and ANDROID_HOME /
the default Android Studio SDK). If it finds none, **Build from car** offers to download a verified copy for you (about
320 MB plus the Android packages, one time) into the kit's own `prereqs` folder - nothing is installed system-wide,
and the downloads are checksum-verified before use. If you prefer to point it at your own JDK/SDK, open
`installer\build-config.json` in Notepad and set **javaHome** and/or **sdk**, then save.

## Quick start
Full step-by-step (with screenshots of the car menus) is in **USING-THE-INSTALLER.md** - open that if any step is unclear.

1. **Unzip** this kit somewhere short, e.g. `C:\HackuraKit`.
2. **(On Wi-Fi) Download the build tools:** double-click `Hackura-Installer.cmd` and click **Build from car**. If you
   do not already have a JDK 17 + Android build tools it downloads a verified copy (~320 MB, one time); it ends with
   **"Car not found"** - that is expected, the tools are now ready.
3. **Put the car in ADB mode:** HOLD **Back + Home + Sideview** -> pick the **bottom option** -> HOLD the three again
   -> **USB Mode** (top-left) -> switch **CARPLAY** to **ADB**.
4. **Connect the laptop** to the car by USB, then click **Check car** (the panel should show Connected).
5. **Compatibility** (if your car has not been checked yet; tested so far: **2019 & 2021 RDX**). MATCH -> continue; not
   a match -> send the report to the developer and stop.
6. **Build from car** -> wait for the output to say **`BUILD COMPLETE`**.
7. **Install / Update** -> it does all the permission/setup. You can then disconnect the laptop.
8. **Put Hackura on the home screen:** on the car home screen swipe **left-to-right** to **All apps**, find **Hackura**,
   add it (hold to place).
9. **Power the car off, then on.**
10. **Plug your phone in** - Hackura should start. (Set Honda's own Android Auto to **Disabled/Never** for that phone.)
11. **Pick your main phone:** in Hackura, **hold the side-panel button** -> **Phone & devices** -> **Make main phone**.
    Tapping the same phone again cycles **Wireless -> USB -> Both -> Neither**.
12. **Go wireless:** after the first USB setup it also works wirelessly; toggle **Wireless Android Auto** on the main
    settings screen if needed (needs the phone paired to the car over **Bluetooth** first).

## What every button does
The top panel is your car at a glance: **Connection**, which **Hackura** build is installed, whether **Start without
laptop** is on, your **Car Wi-Fi settings**, and what **this installer has**. The buttons:
- **Check car** - re-read the car's status / refresh the panel. Run it any time.
- **Compatibility** - check your head unit against the tested ones. Installs nothing; saves a report under
  `installer\reports\`. Do this first.
- **Build from car** - pull your car's material (read-only) and build your own copy of Hackura. (Tester Kit only.)
- **Install / Update** - install the build you just made (or update an existing one) and do all the permission/setup.
  An update keeps your settings.
- **Uninstall** - remove Hackura and put back the car settings it changed (Wi-Fi scans, accessibility). If asked, turn
  Wireless Android Auto OFF in Hackura settings first so it can hand the car's Wi-Fi back.
- **Copy car logs** - copy the logs Hackura saved on the car to your laptop (`installer\car-logs\`). Handy if
  something misbehaves and the developer needs to see it.
- **Find phone** - if your phone is plugged into the *laptop* with USB debugging on, this fills in its serial for you.
- **Phone && devices** - list the devices the car has seen and give them names so you can tell them apart.
- **Main phone serial** (text box) - optional. The phone Hackura should take over. Leave it blank and pick your phone
  on the car instead (Hackura Settings > Phone & devices > Make main phone).
- **Copy Hackura's car logs before uninstalling** (checkbox, on) - saves the car logs before an Uninstall.
- **Return to stock** (checkbox, off) - also clears Honda's "Non authorized" warning history. Only tick this if you are
  done with Hackura and will NOT reinstall.

## Everyday use
**Tapping the Hackura icon:**
- **No phone connected** -> opens **Hackura Settings**.
- **Phone connected and parked** -> opens **Hackura** (your Android Auto).
- **Driving** -> it will not open (the car blocks apps while moving); press the **side-panel button** to jump back to
  Hackura instead.

**The side-panel button:** **press** to jump **back to Hackura** when it is hidden; **hold** it (while **parked**) to
open **Hackura Settings** (you cannot open settings while driving).

**Steering-wheel / console buttons** (skip/track, play-pause, talk -> Gemini, day/night, Home, Back) are all mappable.
See `settings-guide\SETTINGS-REFERENCE.txt` (Buttons page) for exactly what each one does and how to change it.

## Settings
See `settings-guide\SETTINGS-REFERENCE.txt` for what every option does (with screenshots of each page). The handy
hidden one: in **Phone & devices**, tapping a device cycles **USB + Wireless -> USB only -> Wireless only -> Off**.

## (optional) learn your buttons
Ask the developer - this is done live over wireless Android Auto.

## Prefer the command line?
`installer\Build-FromMyCar.ps1` does the Compatibility + Build steps from PowerShell instead of the buttons; then
use **Install / Update** in the window. It reads the same `installer\build-config.json`.

## Safety
- The `work\` folder holds YOUR car's credentials and your built app. Keep it on your laptop; never share it or the
  installed APK. Everyone builds their own.
- At the next car start Honda shows a "Non authorized" warning: tap **Dismiss**. **Never** tap "Remove all".
