# Beginner Setup & Daily Use Guide (Non-Technical Owners)

This step-by-step guide is written for **everyday Acura RDX (2019–2021) and TLX (2021–2023) owners** — **no coding, no rooting, and no terminal commands required**.

> **Time needed:** ~5 minutes once with a Windows laptop + USB cable.  
> **After that:** You never need a laptop again — future phone and car updates install in 1 tap from your Android phone over Wi-Fi.

---

## Step 1 — Download & Unzip on Windows

1. Go to [**Releases**](https://github.com/yeskoldj/Hackura-Precision-Launcher/releases/latest) and, under *Assets*, download **`Source code (zip)`**. It includes the installer and both apps. *(The two `.apk` files are for updates, they do not include the installer.)*
2. Right-click the ZIP file → **Extract All…** into a simple folder (for example `C:\Hackura`).
3. Make sure you have an ordinary **USB data cable** (a cable that transfers files, not a charge-only cable).
   - **PC does not see the car?** Try another data cable and another USB port. If that fails, use a basic USB hub: **PC → hub → cable → car**. It has worked for several owners without changing computers.

---

## Step 2 — Put Your Acura in ADB Mode (30 Seconds, Parked)

Park your car, turn ignition **ON**, and **unplug your phone**.

On your Acura center-console touchpad / physical buttons:

1. Press and **HOLD three buttons together**: **`Back` + `Home` + `Side-Panel`** (the physical right-hand sideview/card button) until the hidden Diagnostics menu appears.
2. Select the **bottom option** (*Detail Information & Setting*).
3. Press and **HOLD `Back` + `Home` + `Side-Panel` again** until the deeper menu opens.
4. Select **`USB Mode`** (top-left).
5. Switch from **`CARPLAY`** to **`ADB`**.

*(Want photos of each car menu? See the community [**Illustrated Head Unit Guide**](https://github.com/bustinjon/RDX-ReverseEngineering-public/wiki/Head-Unit) by `@jefflikesbagels`.)*

---

## Step 3 — Plug In & Double-Click `install-hackura-launcher.cmd`

1. Plug your laptop into the car's **center-console Android Auto / CarPlay USB port**.
2. If the Acura screen asks to *"Allow USB debugging"*, tap **Allow**.
3. Open your extracted folder on Windows and **double-click `install-hackura-launcher.cmd`** *(do NOT double-click `.ps1`)*.
4. Follow the simple prompts on screen:
   - **Stage 1 (Vehicle — ~10 seconds):** Checks your car, verifies compatibility (`Compat`), and installs the Universal Zero-OEM vehicle app.
   - **Stage 2 (Android Phone):** Unplug the laptop from the car, plug in your Android phone (with **USB Debugging** turned ON in Android Developer Options), unlock the phone, tap **Allow**, and press Enter.
   - *(If your phone isn't detected or needs authorization, the installer pauses safely with `[R] Retry`, `[S] Skip`, or `[C] Cancel` — it will **never** reinstall your car!)*

---

## Step 4 — Restart Your Car & One-Time Car Settings

1. Unplug your laptop and **turn the vehicle completely OFF, wait ~10 seconds, and turn it back ON**.
   - **Good to know:** Power-cycling the Acura automatically exits ADB mode and restores **CarPlay / Android Auto** USB mode — you do **not** need to switch it back manually.
2. When the car boots and shows Acura's *"Non-authorized app"* popup, tap **Dismiss** (*never tap "Remove all"* — that uninstalls Hackura).
3. On the Acura screen, disable Acura's factory Android Auto for your phone so it doesn't compete with Hackura:
   - **Settings → Connections → Android Auto → [Your Phone] → Disable** *(do NOT disable Android Auto on your phone itself)*.
4. Put **Hackura** on your car home screen: swipe left-to-right to **All Apps**, press and hold **Hackura**, and place it on your Home screen.

> ### IMPORTANT — Prevent Factory Acura OTA Updates from Breaking Hackura
> 1. On the Acura screen, go to **Home → System Updates → MENU → Auto Download** and turn **Auto Download OFF / Disallow** for every saved Wi-Fi network (home Wi-Fi and phone hotspot).
> 2. Acura's cellular module has no permanent "master off" toggle for checking updates, so a notification may still appear occasionally — **Acura does not force-install firmware silently without your confirmation**. Always **postpone / decline** *"Install Now"* or *"Install while Vehicle OFF"* prompts while Hackura is installed.
> 3. If you ever want to install a factory Acura update later, **uninstall Hackura first** (Step 7 below), apply the Acura update on a stock head unit, and run `Compat` before reinstalling.

---

## Step 5 — How to Open Every Menu in Your Car

| What you want to open | How to open it (while parked) |
|---|---|
| **Precision Launcher (even with no phone plugged in)** | Tap the **Hackura** icon on the Acura Home screen / *All Apps*. |
| **Cockpit Menu** *(Themes, 7 Clocks, Text Size, Cluster MID Gauges, Split Screen, IP, Updates)* | Tap the **`Cockpit Menu`** button at the bottom-left of Precision Launcher. |
| **Hackura Settings** *(Wireless AA, Steering-Wheel Buttons, Phone & Devices, Clean Uninstall)* | Either tap **`Cockpit Menu → System → Hackura Settings`** (under *About*), **OR** **press and hold the physical Side-Panel button** while parked. |
| **Native Sport Cockpit View** *(G-Meter, Speed, Sport MID)* | Tap **`Sport View`** at the top-right of Precision Launcher (or **`Cockpit Menu → Cluster & Sport → Open Sport View`**). |
| **Switch between Android Auto, Video App, Split Screen & Launcher** | **Single-press the physical Side-Panel button** anytime to cycle: `Android Auto → Open App → Split Screen → Precision Launcher`. |

---

## Step 6 — Connect Your Phone & Car (One-Time Connectivity Setup)

Pick the mode that matches how you use Android Auto:

### Recommended: Wired USB or Wireless AA Dongle + Phone Hotspot (Drop-Free Audio)
1. **On your Acura:**
   - Open **`Cockpit Menu → System → Hackura Settings`**.
   - Open **Phone & devices**, select your phone as **Main phone**, and tap it to set **`USB Only`**.
   - On the main Hackura Settings screen, turn **`Wireless Android Auto` OFF** *(and if using a wireless AA USB dongle, turn **`Stuck-screen protection` OFF**)*.
2. **Connect the car to your phone's hotspot:**
   - Turn on **Mobile Hotspot** on your Android phone *(if using a wireless AA dongle, enable **Wi-Fi Sharing** if supported)*.
   - Open Acura's factory **Wi-Fi** settings and connect the car to your phone's hotspot.
3. **Enter the vehicle IP in Hackura Launcher:**
   - On the car, open **`Cockpit Menu → System`** (*Connectivity*) and note the **`IP:`** address (tap **Refresh** if it just connected).
   - On your phone, open **Hackura Launcher → `⚙ Settings (Name, Animation & IP)`** → tap **`Find vehicle on Wi-Fi`** (or type the IP into **`Receiver IPv4`**, keep **`TCP port`** at **`5299`**) → tap **`Save`**.
4. **Enable hands-free auto-connect:**
   - Ensure your phone is paired with the car over Bluetooth (**`HandsFreeLink`**).
   - In **Hackura Launcher**, tap **`Link Car BT`** → pick **`HandsFreeLink`** (keep **`Auto-connect Standby when car Bluetooth connects`** checked).
   - Tap **`▶ Connect Hands-Free Standby (Precision Launcher)`** to verify live connection.
   - In Android Settings, set **Apps → Hackura Launcher → Battery → Unrestricted**.

### Alternative: Built-In Hackura Wireless AA (No Dongle, No Hotspot)
1. On the car (**`Cockpit Menu → System → Hackura Settings`**), turn **`Wireless Android Auto` ON**.
2. Pair Bluetooth (**`HandsFreeLink`**), leave phone Wi-Fi **ON** and turn **Mobile Hotspot OFF** (running both can make Android Auto choppy).
3. In **Hackura Launcher**, confirm **`Receiver IPv4`** is **`192.168.49.1`** / port **`5299`**, tap **`Link Car BT`** (`HandsFreeLink`), and tap **`▶ Connect Hands-Free Standby (Precision Launcher)`**.

---

## Step 7 — Returning to Stock Anytime (Clean Uninstall / Dealer Mode)

Hackura runs as a regular overlay app without modifying Acura's factory software. To remove everything cleanly:

- **No Laptop Needed (In the Car):** Open **`Cockpit Menu → System → Hackura Settings → Developer`** → tap **`Clean Uninstall (Dealer Mode)`** twice to confirm. It restores Wi-Fi, Accessibility, and `install_non_market_apps=0`, cleans caches, and opens Android's Uninstall prompt.
- **From Laptop:** Double-click **`install-hackura-launcher.cmd`** → run `install-hackura-launcher.cmd vehicle-menu` → choose **Uninstall** (saves car logs first; tick *Return to stock* only if you want to clear Acura's *"Non-authorized"* history permanently).
