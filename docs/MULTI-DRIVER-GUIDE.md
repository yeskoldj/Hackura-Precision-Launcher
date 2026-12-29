# Multi-Driver Guide — Sharing One Acura with 2–3 Drivers

Hackura Precision Launcher supports **up to 3 independent driver profiles (`Driver 1`, `Driver 2`, `Driver 3`)** on a single Acura RDX / TLX, plus **1 Main Phone + up to 4 Extra Phones** for Fullscreen Android Auto.

Each driver automatically gets their own:
- Name & greeting (`GOOD MORNING · NAME`)
- Theme, clock style, custom wallpaper, and idle widget
- Adaptive / Fixed App Panel layout, visible/hidden apps, favorites, and app order
- Quick Switcher button mode, touchpad pointer mode, and cluster MID units (`MPH` / `KM/H`)
- **100% private Car Browser logins** (YouTube, Spotify, Plex, Netflix cookies stay strictly on each driver's own phone — never shared or stored on the car!)

---

## 1. One-Time Setup for Each Additional Driver

### On the Acura (original OEM settings)
1. Pair the second driver's Android phone to the car via **Bluetooth (`HandsFreeLink`)**.
2. Open **Acura Settings → Connections → Android Auto**, select the second driver's phone, and set it to **Disable / Never** (so factory Android Auto never competes with Hackura).
3. Open **Acura Settings → Connections → Wi-Fi** and connect the Acura once to the second driver's **Mobile Hotspot** (so the car remembers both drivers' hotspots).

### In Hackura on the Acura
1. Open **Cockpit Menu → System → Hackura Settings**.
2. Under **Phones**, authorize the second driver's phone (up to 4 extra phones supported alongside the main phone) and set USB/Wireless preference as needed.

### On the Second Driver's Android Phone
1. Install **Hackura Launcher** (`HackuraLauncher-v5.6.8.apk` or newer).
2. Open **Hackura Launcher → ⚙ Settings**:
   - Enter their **Driver Name** (for greeting & profile label).
   - Pick their preferred **Welcome Animation** & **Theme**.
   - Tap **Save**.
3. Tap **Link Car BT** and select the Acura's **HandsFreeLink**.
4. Set **Hackura Launcher → Battery → Unrestricted** in Android Settings.
5. Turn on Mobile Hotspot and tap **▶ Connect Hands-Free Standby**.

---

## 2. How Automatic Driver Recognition Works

- Each phone running Hackura Launcher `v5.6.8+` sends a unique, anonymous `driverId` when it connects in Hands-Free Standby.
- **Driver 1** automatically binds to the first phone (preserving all existing settings on upgrade).
- When **Driver 2** connects their phone for the first time, Precision Launcher automatically assigns **Profile 2** without overwriting Driver 1's theme, wallpaper, layout, or hidden apps.
- On every future trip, connecting Driver 1's phone instantly loads **Profile 1**, and connecting Driver 2's phone instantly loads **Profile 2** — no reboot required.

---

## 3. Manual Profile Switching

You can also switch profiles anytime directly on the car screen:
- Open **Cockpit Menu → Home & Layout → DRIVER → Profile**
- Select **Driver 1**, **Driver 2**, or **Driver 3**

Changes take effect immediately.

---

## 4. Preventing Competing Connections (When Both Phones Are in the Car)

When two authorized drivers ride together in the same car:
1. **Wi-Fi / Hotspot priority:** Keep **only the active driver's Mobile Hotspot ON** (or both phones can stay on the active driver's hotspot/dongle). If two remembered hotspots are on simultaneously, the Acura connects to whichever Wi-Fi network it sees first.
2. **USB Android Auto priority:** Only plug the active driver's phone into the center-console Android Auto USB port.
3. **Wireless AA / SmartBox:** Keep `Wireless Android Auto` set intentionally per phone in **Cockpit Menu → System → Hackura Settings** so the passenger's phone does not hijack the driver's session.
4. **If Standby won't connect when switching drivers:** Open **Hackura Launcher → Connection Doctor** and tap **Auto-Find Vehicle on Wi-Fi / Hotspot** (Standby also auto-recovers changed hotspot IPs automatically after 2 retries).
