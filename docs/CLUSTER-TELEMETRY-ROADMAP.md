# Acura OEM Speedometer MID & Upcoming OBD-II / KTuner Telemetry Roadmap

Hackura Precision Launcher unlocks **live full-color `120×120` custom graphics** directly inside the OEM **Acura RDX (2019–2021) / TLX (2021–2023)** speedometer Multi-Information Display (MID) — **with zero root and zero modifications to the gauge cluster firmware**.

---

## 1. What Works Today for Everyone (No Extra Hardware Required)

Inside **Cockpit Menu → Clock**, you can enable **Cluster MID** (default: **`Off`**) using the head unit's built-in GPS and system clock:

| Setting | Options | What It Shows on the OEM Speedometer MID (`Navigation` tab) |
|---|---|---|
| **Cluster MID** | `Off` · `Digital` · `Sport Arc` · `0-60` · `Speed+Clk` | Renders a live, theme-matched `120×120` full-color gauge (clean digital speed, 270° Type S radial arc, automatic 0–60 MPH / 0–100 KM/H sprint timer, or hybrid speed + clock). |
| **MID top line** | `Time` · `Max Spd` · `Altitude` · `Drive` · `Compass` | Shows actionable driving info in the OEM top text line (e.g., `W · 1:42`, `W · MAX 78`, `W · 1240 FT`, `W · 00:24`, or `WEST` / `PARKED`) — zero wasted branding space. |
| **Speed units** | `MPH` · `KM/H` | Switches both the Cluster MID gauge and the optional Launcher Speed widget simultaneously. |
| **MID trip** | `Off` · `Trip mi` | Keeps the left OEM distance slot completely clean (`Off`) or displays a live GPS trip odometer (`12.4 mi` / `19.8 km`). |

- **Automatic Google Maps / Waze Yield:** The moment you start turn-by-turn navigation in Android Auto, Hackura automatically pauses the custom MID gauge and restores standard Acura turn arrows. When you arrive or cancel your route, your chosen MID gauge returns automatically.
- **No Phone App Update Needed:** Runs 100% on the vehicle head unit.

---

## 2. Verified Hardware Boundaries of the 2019–2021 RDX / 2021–2023 TLX Cluster

Verified directly against the production Acura Android 5.1.1 head unit (`gen1CBD_HS`, `tjba` framework JARs):

- **MID Tabs Accessible from Android (No Root):**
  1. **`Navigation` tab:** Full-color `120×120` ARGB bitmap (`onGetManeuverTypeImage`, live refresh at 2+ FPS via `COSTIMIZED_MANEUVER_1..30`), ~14-character top text line, and optional left distance field.
  2. **`Audio` tab:** Now Playing text metadata (title, artist, album, Play/Pause) via `MediaBrowserService` — already used for both Android Auto and Car Apps (YouTube, Spotify, Plex, Netflix).
- **MID Tabs Owned Exclusively by the Gauge Cluster MCU (Not Modifiable from Android):**
  - `Minimal`, `Trip Computer`, `TPMS`, `AWD Torque`, `Maintenance`, and the physical/OEM dial graphics are rendered internally by the cluster microcontroller over CAN/MOST150 and accept no custom graphics from Android.
- **Native Vehicle Telemetry Permissions:**
  - Honda's internal vehicle bus services (`AUTOMOTIVE_VCS_SERVICE`, `AUTOMOTIVE_STATE_SERVICE`, `SPEED_SENSOR`, `HUD_SERVICE`, `HVAC_SERVICE`) all enforce `protectionLevel: signature|system`. Third-party apps without root or Honda system signing cannot read CAN vehicle speed, turbo boost, coolant temp, or fuel level directly from Android.

---

## 3. Upcoming Separate Expansion — Live ECU / Boost / Temps via OBD-II Bluetooth & KTuner Research

Because Honda locks internal CAN services on Android, **bringing real-time engine & ECU telemetry directly onto the OEM speedometer MID** will ship as an **optional, separate add-on module** requiring an **external OBD-II Bluetooth adapter** (purchased separately).

### Hardware Required (Planned)
- Any standard **OBD-II Bluetooth adapter** plugged into the car's OBD-II port (for example **OBDLink LX / MX+** or a reliable **ELM327 Bluetooth** adapter — typically $15–$80, no laptop required for daily driving).
- **KTuner V2 research (in progress):** We are also investigating KTuner V2's direct ECU parameters on Windows/USB to identify which Honda-specific PIDs (such as Knock Count / K.CON, Gear 1–10, and Oil Temp) can be mapped alongside standard OBD-II PIDs.

### First Findings (2021 RDX, idling, VEEPEAK Bluetooth LE adapter)
- The engine and transmission computers answer standard OBD-II requests (ISO 15765-4, 29-bit, 500 kbps). 47 standard values are available and the main ones update about twice a second.
- **Useful for Hackura:** RPM, speed, engine load, throttle and pedal position, manifold and boost pressure, coolant and intake temperature, fuel level, fuel rate, voltage and torque.
- **Not offered through standard OBD-II on this car:** odometer, oil temperature and outside temperature. Tire pressures, AWD data and transmission fluid temperature would need Honda-specific requests.
- The adapter identifies as `ELM327 v1.5` and rejects the extended `ST` commands of OBDLink-type adapters.

### Next Tests (parked, engine running, read-only, not run yet)
1. Find which modules answer.
2. Try published Honda leads for transmission fluid temperature (`22 2201`, `22 3083`) and tire pressures. They come from other sources and are unconfirmed on the RDX.
3. Scan for undocumented values and log them beside known sensors.
4. Check whether the head unit can connect to a Bluetooth LE adapter.

### Planned Live Gauges for the OEM Speedometer MID (`120×120`)
Once connected to the phone app over Bluetooth and forwarded over the existing Hackura link (`TCP 5299`):
- **0-Lag CAN Vehicle Speed (VSS):** Instant digital speed directly from the ECU (works in tunnels and parking garages with zero GPS lag).
- **Live Turbo Boost Gauge (PSI / BAR):** Radial Type S boost arc + numeric PSI readout in the `120×120` MID canvas.
- **Engine Temps & Health:** Coolant Temp (ECT), Intake Air Temp (IAT — crucial for spotting heat soak on the 2.0T), Battery Voltage, and Throttle %.
- **Live RPM / Shift Indicator:** Dynamic color-shifting arc for redline shift cues.

> **Status:** Research & architecture phase. The GPS-based **Digital Speedometer, Sport Arc, 0–60 Timer, and Speed + Clock** modes work **today** with zero extra hardware; OBD-II Bluetooth / ECU telemetry will be released separately once field-tested.
