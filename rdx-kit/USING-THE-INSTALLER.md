# Using the Hackura Installer

A step-by-step guide to installing Hackura on an Acura head unit with the Hackura Installer.
Everything happens in **one window** — you don't need to touch PowerShell.

There are two forms of the installer:
- **Tester Kit** — builds Hackura **from your own car**, then installs it. Has a **Build from car** button.
  (Nothing in the kit is tied to anyone else's vehicle; your build uses material pulled from *your* car, and it never
  leaves your laptop.)
- **Operator copy** — already contains a build, so it has **no Build from car** button. Skip the dependency/build steps.

> **First time? Do it on a call/chat with the developer.** Hackura has been proven on one car so far.

---

## What you need
- **Windows 10/11.** Nothing else to install — the installer uses the **PowerShell that's already built into Windows**.
- Your car **parked**, engine or accessory on, connected to the laptop by **USB**. (Your phone isn't needed until the end.)

> **What about the build tools?** *(Tester Kit only.)* To build Hackura from your car it needs a **JDK 17** and the
> **Android build tools**. You don't have to install or configure anything: the installer first looks for ones you may
> already have (it checks `JAVA_HOME`, Program Files, Android Studio's bundled JDK, `ANDROID_HOME`, and the default
> Android Studio SDK), and if it finds none it **offers to download a verified copy for you** — about 320 MB plus the
> Android packages, one time, into the kit's own `prereqs\` folder. Nothing is installed system-wide, and every
> download is checksum-verified before use. Prefer to use your own? See
> **[Installing the prerequisites yourself](#installing-the-prerequisites-yourself-optional)** at the bottom.

---

## Step 1 — Unzip the installer
Unzip the Tester Kit anywhere (a short path like `C:\HackuraKit` is best). Open the folder — you'll see
**`Hackura-Installer.cmd`** and this guide at the top. Double-click **`Hackura-Installer.cmd`** to open the one window
you'll use for everything. On startup it also quietly checks for a newer installer and, if one is out, prints a
one-line notice in the log — it never interrupts you and does nothing if you're offline.

## Step 2 — Download the build tools *(on Wi-Fi, Tester Kit only)*
Before you go to the car, while you still have Wi-Fi, click **Build from car** once to fetch the build tools. If you
don't already have a JDK 17 + Android build tools, it asks to download a verified copy (**about 320 MB**, one time)
into the kit's `prereqs\` folder — click **Yes**. It will finish by saying **"Car not found"** — that's expected; the
tools are now downloaded and ready. (If you already have the tools it finds them and skips the download. Nothing is
installed system-wide, and every download is checksum-verified.)

## Step 3 — Put the car in ADB mode
1. On the car, press and **HOLD** three buttons at once: **Back + Home + Sideview** (the side-panel button). A hidden
   diagnostic menu pops up.
2. Choose the **bottom option** to open the settings list.
3. **HOLD Back + Home + Sideview again.**
4. **USB Mode** appears in the **top-left**. Select it.
5. The choices are **CARPLAY** (default) and **ADB**. Switch to **ADB**.

## Step 4 — Connect the laptop to the car
Connect the laptop to the car with the **USB** cable (car parked, engine or accessory on). Back in the installer, click
**Check car** — the top panel should show **Connected**.

## Step 5 — Compatibility *(if your car hasn't been checked yet)*
If your head unit model/year hasn't been confirmed already (**tested so far: 2019 & 2021 RDX**), click **Compatibility**.
It only reads the car — installs nothing — and saves a report under `installer\reports\`.
- **MATCH** → continue.
- **Not a match** → stop and send the report to the developer; the installer is only validated for matching units so far.

## Step 6 — Build from car
Click **Build from car**. It pulls your car's material (read-only) and compiles **your own copy** of Hackura (about a
minute). Wait for the output to say **`BUILD COMPLETE`**.

## Step 7 — Install / Update
Click **Install / Update**. It installs the build and does all the permission/setup (secure-settings grant,
accessibility auto-accept, start-without-laptop). **An update keeps your settings.** When it finishes, you can
disconnect the laptop.

## Step 8 — Put Hackura on the home screen
On the car's home screen, **swipe left-to-right** to the **All apps** list, find **Hackura**, and add it to the home
screen (hold the icon to place/move it).

## Step 9 — Power the car off, then on
Fully power the car off and back on so Hackura starts cleanly.

## Step 10 — Plug your phone in
Connect your phone by USB. **Hackura should start.** (Set Honda's own Android Auto to **Disabled/Never** for that phone
under car **Settings > Connections > Android Auto > your phone > Disable**, so it doesn't compete with Hackura.)

## Step 11 — Pick your main phone
In Hackura, **hold the side-panel button** to open **Settings > Phone & devices**, then select your phone to **Make main
phone**. Until you do this, Hackura won't take over automatically. **Tapping the same phone again cycles its connection
mode: Wireless → USB → Both → Neither.**

## Step 12 — Go wireless
Once your phone has been set up **once over the USB cable**, it should also work **wirelessly**. You may need to toggle
**Wireless Android Auto** on the main settings screen to start it. (Wireless needs the phone **paired and connected to
the car over Bluetooth** first — the car uses Bluetooth to start the wireless link. No Bluetooth = no wireless; use the
USB cable instead.)

## Everyday use — what the Hackura icon does
- **Phone not connected** → the icon opens **Hackura Settings**.
- **Phone connected (parked)** → the icon opens **Hackura** (your Android Auto).
- **Driving** → the car blocks apps while moving, so the icon won't open it; **press the side-panel button** to jump
  back to Hackura instead.

---

## What each button does
- **Check car** — re-read the car's status and refresh the top panel. Safe to run any time.
- **Compatibility** — check your head unit against the tested ones. Installs nothing; saves a report. Do this first.
- **Build from car** *(Tester Kit only)* — pull your car's material (read-only) and build your own copy of Hackura.
- **Install / Update** — install the build (or update an existing one) and do all the setup. An update keeps your settings.
- **Uninstall** — remove Hackura and put back the car settings it changed (Wi-Fi scans, accessibility).
- **Copy car logs** — copy the logs Hackura saved on the car to your laptop (`installer\car-logs\`). Handy if something
  misbehaves and the developer needs to see it.
- **Find phone** — if your phone is plugged into the **laptop** with USB debugging on, this fills in its serial.
- **Phone & devices** — list the devices the car has seen and name them so you can tell them apart.
- **Main phone serial** (text box) — optional. Leave it blank and pick your phone on the car instead (Step 11).
- **Copy Hackura's car logs before uninstalling** (checkbox, on) — saves the car logs before an Uninstall.
- **Return to stock** (checkbox, off) — also clears Honda's "Non authorized" warning history. Only tick this if you're
  done with Hackura and won't reinstall.

---

## Troubleshooting
- **"Install / Update" is grayed out.** No app is staged yet. In the **Tester Kit**, run **Build from car** first
  (Step 6) and wait for **BUILD COMPLETE** — that stages the app and the button lights up. (An **operator copy** with no
  build attached can only run Compatibility.)
- **Build from car asks to download ~320 MB.** That's normal when you don't already have a JDK 17 + Android build
  tools — click **Yes** and it fetches a verified copy into `prereqs\` (one time). If you'd rather not download, click
  No and install them yourself (see below), or point `installer\build-config.json` at ones you already have.
- **"Checksum mismatch ... the download was discarded."** A download didn't match its pinned hash (corrupted or
  interrupted). Just click **Build from car** again to re-download. If it keeps happening, your network may be altering
  downloads — install the tools yourself instead (see below).
- **The download fails (no internet / blocked).** Install the tools yourself (see
  **[Installing the prerequisites yourself](#installing-the-prerequisites-yourself-optional)**), then build again.
- **Car not detected / Compatibility can't read it.** Re-do Step 3 (ADB mode), reseat the USB cable, and click **Check car**.
- **Uninstall stalls.** Turn **Wireless Android Auto OFF** in Hackura settings first, so it can hand the car's Wi-Fi back,
  then Uninstall.
- **"Non authorized" warning on the car after installing.** Tap **Dismiss**. **Never** tap "Remove all".

## Installing the prerequisites yourself (optional)

**You usually don't need this.** If you don't already have a JDK 17 + Android build tools, **Build from car** offers to
download a verified copy for you (Step 2). This section is only for people who'd rather supply their own, or whose
network blocks the automatic download. Install each with its **default options** — the installer then **finds them
automatically**, so you never set a path. (No PowerShell 7 needed — the installer uses the one built into Windows.)

### 1. JDK 17 (Eclipse Temurin)
- Download: **https://adoptium.net/temurin/releases/?version=17** — set **Operating System: Windows**,
  **Architecture: x64**, **Package Type: JDK**, and get the **`.msi`**.
- Run it and accept the defaults. It installs to `C:\Program Files\Eclipse Adoptium\jdk-17...`, which the installer
  checks automatically. It **must be version 17** — not 8, 11, or 21.

### 2. Android SDK — needs build-tools 32.0.0 or newer *and* an API 33 or newer platform (Android 13 works)
**Easiest (recommended): Android Studio**
- Download: **https://developer.android.com/studio**. Install it and open it once, letting first-run setup finish
  (that installs the SDK).
- Open the **SDK Manager** — on the welcome screen: **More Actions > SDK Manager**; or in a project: **Tools > SDK Manager**.
- **SDK Platforms** tab → tick **Android 13.0 ("API 33")** → **Apply**.
- **SDK Tools** tab → tick **Show Package Details** (lower right) → under **Android SDK Build-Tools**, tick **32.0.0** → **Apply**.
- The **Android SDK Location** shown at the top (default `C:\Users\<you>\AppData\Local\Android\Sdk`) is auto-detected —
  you don't type it anywhere.

**Lighter (no IDE): command-line tools**
- Download **"Command line tools only"** from the bottom of **https://developer.android.com/studio**, unzip it, then run:
  ```
  cmdline-tools\bin\sdkmanager.bat "platform-tools" "platforms;android-33" "build-tools;32.0.0"
  ```
- Either put the SDK at `%LOCALAPPDATA%\Android\Sdk`, or set a user environment variable **`ANDROID_HOME`** to the SDK
  root (the folder holding `platforms\` and `build-tools\`). The installer checks both.

### After installing
Run the installer again and click **Build from car**. It prints **"Found JDK 17"** and **"Found Android SDK"** and
builds. If something's still missing it names exactly which piece — install that one and retry. (You only ever edit
`installer\build-config.json` by hand if you keep the tools in an unusual location.)

## Keep private
Your `work\` folder (your car's credentials + the built app), `owner-key\` (your signing key), and the installed APK are
**local only** — never share them. Everyone builds their own from their own car.

## Prefer the command line?
`installer\Build-FromMyCar.ps1` runs the Compatibility + Build steps from PowerShell (same auto-detection); then use
**Install / Update** in the window.
