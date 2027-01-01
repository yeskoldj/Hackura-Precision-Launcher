"""Host unit tests for extensible TelemetryBus, NativeOemTelemetryProvider parsers, and SportCockpitTheme."""
import subprocess, tempfile
from pathlib import Path

root = Path(__file__).resolve().parent.parent
jdk = root / 'rdx-kit/prereqs/jdk17/bin'
android_jar = root / 'rdx-kit/prereqs/android-sdk/platforms/android-33/android.jar'
src_dir = root / 'rdx-kit/app-source/usb-helper/source/com/rdx/fullscreen/usbhelper'

test_java = r"""
package com.rdx.fullscreen.usbhelper;

public class TestSportTelemetry {
    static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
    }

    static boolean near(double a, double b) { return Math.abs(a - b) < 1e-6; }

    static void testZero() {
        TelemetryBus bus = new TelemetryBus();
        check(bus.stillG(0L) == null, "no samples, no zero");
        bus.publishHondaG(0.43, -0.05, 1000L, 5000L, true);
        bus.publishHondaG(0.44, -0.05, 2400L, 5000L, true);
        check(bus.stillG(2400L) == null, "two samples are not enough");
        bus.publishHondaG(0.42, -0.05, 3800L, 5000L, true);
        double[] z = bus.stillG(3800L);
        check(z != null && near(z[0], 0.43) && near(z[1], -0.05), "average while still");
        bus.setHondaZero(z[0], z[1]);
        bus.publishHondaG(0.43, -0.05, 5200L, 5000L, true);
        TelemetrySample s = bus.resolveReal(TelemetrySample.CH_G_FORCE, 5200L);
        check(near(s.value, 0) && near(s.value2, 0), "parked reads zero");
        z = bus.stillG(5200L);
        check(z != null && near(z[0], 0.43), "setting zero twice does not add up");
        bus.publishHondaG(0.43, 0.30, 6600L, 5000L, true);
        check(bus.stillG(6600L) == null, "moving refuses zero");
        check(bus.stillG(60000L) == null, "old samples refuse zero");
        TelemetryBus wild = new TelemetryBus();
        for (int i = 1; i < 5; i++) wild.publishHondaG(1.5, 0, i * 1000L, 5000L, true);
        check(wild.stillG(4000L) == null, "an impossible offset is not accepted");
    }

    public static void main(String[] args) {
        testZero();
        TelemetryBus bus = new TelemetryBus();

        // The same move must land on the same spot of the screen for each way the sensor can sit, with or without an offset.
        for (int turns = 0; turns < 4; turns++) for (double off : new double[]{0d, 0.43d}) {
            bus.setHondaAxes(turns);
            bus.setHondaZero(off, -0.05 * (off > 0 ? 1 : 0));
            // Expected screen coordinates for acceleration, braking, left and right.
            for (int[] xy : new int[][]{{0,1},{0,-1},{-1,0},{1,0}}) {
                bus.clear();
                double x=xy[0]*0.5, y=xy[1]*0.5;
                double[][] raw = {{x,y},{-y,x},{-x,-y},{y,-x}};
                bus.publishHondaG(raw[turns][0] + off, raw[turns][1] - (off > 0 ? 0.05 : 0), 1000L, 5000L, true);
                double[] dot=bus.sampleVisualG(1000L);
                check(near(TelemetryBus.radarOffset(dot[0]),x) && near(TelemetryBus.radarOffset(dot[1]),y), "radar direction");
                check(near(bus.performance().getPeakAccelG(),Math.max(0,y)), "acceleration axis");
                check(near(bus.performance().getPeakBrakeG(),Math.max(0,-y)), "braking axis");
                check(near(bus.performance().getPeakLatG(),Math.abs(x)), "lateral axis");
            }
        }
        bus.setHondaAxes(0);
        bus.setHondaZero(0d, 0d);
        check(!bus.resolveReal(TelemetrySample.CH_G_FORCE,1000L).isUsable(1000L), "old axis sample cleared");
        bus.clear();

        // 1. Empty bus -> OFFLINE, never usable
        TelemetrySample empty = bus.resolveReal(TelemetrySample.CH_G_FORCE, 1000L);
        check(!empty.available && !empty.isUsable(1000L) && "OFFLINE".equals(empty.statusBadge(1000L)),
            "empty sample must be OFFLINE");

        // 2. Native OEM G-Force beats Phone Sensor; staleness triggers automatic fallback!
        bus.publish(TelemetrySample.CH_G_FORCE, TelemetrySample.SRC_NATIVE_OEM, 0.35, -0.20, 1000L, 5000L, true, false);
        bus.publish(TelemetrySample.CH_G_FORCE, TelemetrySample.SRC_NATIVE_OEM, 0.45, -0.10, 2000L, 5000L, true, false);
        bus.publish(TelemetrySample.CH_G_FORCE, TelemetrySample.SRC_PHONE_SENSOR, 0.12, 0.05, 2100L, 3000L, true, false);

        TelemetrySample r1 = bus.resolveReal(TelemetrySample.CH_G_FORCE, 2200L);
        check(r1.source == TelemetrySample.SRC_NATIVE_OEM, "OEM must have priority over phone sensor");
        check(Math.abs(r1.value - 0.45) < 1e-6, "OEM lateral G value");
        check(r1.updateHz > 0.9f && r1.updateHz < 1.1f, "Empirical 1 Hz measured: " + r1.updateHz);
        check("LIVE".equals(r1.statusBadge(2200L)), "Status LIVE");

        // Now advance past OEM stale window (2000 + 5000 = 7000ms) while phone sensor is refreshed
        bus.publish(TelemetrySample.CH_G_FORCE, TelemetrySample.SRC_PHONE_SENSOR, 0.25, 0.15, 7500L, 3000L, true, false);
        TelemetrySample r2 = bus.resolveReal(TelemetrySample.CH_G_FORCE, 7600L);
        check(r2.source == TelemetrySample.SRC_PHONE_SENSOR, "Stale OEM must fall back to fresh phone sensor");
        check(Math.abs(r2.value - 0.25) < 1e-6, "Phone sensor fallback value");

        // Disconnect phone sensor immediately -> must NOT wait for timeout, returns stale/offline cleanly
        bus.disconnectSource(TelemetrySample.SRC_PHONE_SENSOR);
        TelemetrySample r3 = bus.resolveReal(TelemetrySample.CH_G_FORCE, 7650L);
        check(!r3.isUsable(7650L), "Disconnected fallback must not be usable");

        // 3. Simulated OBD MUST NEVER leak when allowSimulated == false
        bus.publish(TelemetrySample.CH_BOOST_PSI, TelemetrySample.SRC_OBD_SIM, 18.5, 0.0, 8000L, 1500L, true, true);
        TelemetrySample boostRealOnly = bus.resolveReal(TelemetrySample.CH_BOOST_PSI, 8100L);
        check(!boostRealOnly.isUsable(8100L) && !boostRealOnly.simulated, "Simulated data must NEVER leak to resolveReal");
        TelemetrySample boostSimOk = bus.resolve(TelemetrySample.CH_BOOST_PSI, 8100L, true);
        check(boostSimOk.isUsable(8100L) && boostSimOk.simulated && "SIM".equals(boostSimOk.statusBadge(8100L)),
            "Simulated badge must be SIM when explicitly allowed");

        // Real OBD_BLE overrides OBD_SIM automatically when connected
        bus.publish(TelemetrySample.CH_BOOST_PSI, TelemetrySample.SRC_OBD_BLE, 14.2, 0.0, 8200L, 1500L, true, false);
        TelemetrySample boostRealNow = bus.resolve(TelemetrySample.CH_BOOST_PSI, 8250L, true);
        check(boostRealNow.source == TelemetrySample.SRC_OBD_BLE && !boostRealNow.simulated && "LIVE".equals(boostRealNow.statusBadge(8250L)),
            "Real OBD_BLE must override OBD_SIM");

        // 4. Visual interpolation smooths without altering raw peak G or fabricating timestamps
        bus.clear();
        bus.publish(TelemetrySample.CH_G_FORCE, TelemetrySample.SRC_NATIVE_OEM, 0.80, 0.60, 10000L, 5000L, true, false);
        check(Math.abs(bus.getPeakTotalG() - 1.0d) < 1e-6, "Peak total G = hypot(0.8, 0.6) = 1.0");
        double[] g0 = bus.sampleVisualG(10000L);
        check(Math.abs(g0[0] - 0.80) < 1e-6, "First visual sample snaps cleanly");
        bus.publish(TelemetrySample.CH_G_FORCE, TelemetrySample.SRC_NATIVE_OEM, 0.0, 0.0, 10100L, 5000L, true, false);
        double[] g1 = bus.sampleVisualG(10150L);
        check(g1[0] > 0.05 && g1[0] < 0.79, "Visual G interpolates smoothly between 1 Hz updates: " + g1[0]);
        check(Math.abs(bus.getPeakTotalG() - 1.0d) < 1e-6, "Peak G preserved");
        bus.resetPeaks();
        check(bus.getPeakTotalG() == 0d, "Reset peaks clears peak");

        // 5. IDS Mode parser & step bounds
        check(NativeOemTelemetryProvider.parseIdsModeLabel("Dynamic Mode 6:40 SNOW COMFORT SPORT SPORT+") == TelemetrySample.IDS_UNKNOWN,
            "Composite dialog header must NOT falsely match a single mode");
        check(NativeOemTelemetryProvider.parseIdsModeLabel("SNOW") == TelemetrySample.IDS_SNOW, "SNOW");
        check(NativeOemTelemetryProvider.parseIdsModeLabel("Comfort") == TelemetrySample.IDS_COMFORT, "COMFORT");
        check(NativeOemTelemetryProvider.parseIdsModeLabel("SPORT") == TelemetrySample.IDS_SPORT, "SPORT");
        check(NativeOemTelemetryProvider.parseIdsModeLabel("SPORT+") == TelemetrySample.IDS_SPORT_PLUS, "SPORT+");
        // Acura marks the active mode only with a highlight behind its label
        java.util.Map<String, String> rows = new java.util.HashMap<String, String>();
        rows.put("first", "SNOW"); rows.put("second", "COMFORT"); rows.put("third", "SPORT"); rows.put("fourth", "SPORT+");
        check(NativeOemTelemetryProvider.idsModeFromHighlight(java.util.Arrays.asList("second"), rows) == TelemetrySample.IDS_COMFORT, "highlight Comfort");
        check(NativeOemTelemetryProvider.idsModeFromHighlight(java.util.Arrays.asList("fourth"), rows) == TelemetrySample.IDS_SPORT_PLUS, "highlight Sport+");
        check(NativeOemTelemetryProvider.idsModeFromHighlight(java.util.Arrays.asList("second", "third"), rows) == TelemetrySample.IDS_UNKNOWN, "two highlights = mid-change");
        check(NativeOemTelemetryProvider.idsModeFromHighlight(new java.util.ArrayList<String>(), rows) == TelemetrySample.IDS_UNKNOWN, "no highlight");
        check("second".equals(NativeOemTelemetryProvider.idsRowOf("com.honda.ids:id/ids_second_mode_selected_background", "_mode_selected_background")), "row id");
        check(NativeOemTelemetryProvider.idsRowOf("com.honda.ids:id/ids_clock", "_mode_text_view") == null, "other view");
        check("amber_sport".equals(SportCockpitTheme.launcherThemeForIdsMode(TelemetrySample.IDS_SPORT))
            && SportCockpitTheme.launcherThemeForIdsMode(TelemetrySample.IDS_UNKNOWN) == null, "launcher color per mode");
        final int[] moved = {0};
        bus.clear();
        TelemetryBus.driveModeChanged = new Runnable() { public void run() { moved[0]++; } };
        NativeOemTelemetryProvider.onIdsModeObserved(bus, TelemetrySample.IDS_COMFORT, 100L);
        NativeOemTelemetryProvider.onIdsModeObserved(bus, TelemetrySample.IDS_COMFORT, 200L);
        NativeOemTelemetryProvider.onIdsModeObserved(bus, TelemetrySample.IDS_SPORT, 300L);
        TelemetryBus.driveModeChanged = null;
        check(moved[0] == 2, "launcher told only when the mode changes: " + moved[0]);
        check(NativeOemTelemetryProvider.stepIdsMode(TelemetrySample.IDS_SPORT_PLUS, +1) == TelemetrySample.IDS_SPORT_PLUS, "Upper clamp");
        check(NativeOemTelemetryProvider.stepIdsMode(TelemetrySample.IDS_SNOW, -1) == TelemetrySample.IDS_SNOW, "Lower clamp");

        // 6. Theme & Solar Day/Night hysteresis + LCD fallback
        bus.clear();
        NativeOemTelemetryProvider.onIdsModeObserved(bus, TelemetrySample.IDS_SPORT_PLUS, 20000L);
        bus.publish(TelemetrySample.CH_SOLAR_ELEVATION, TelemetrySample.SRC_NATIVE_OEM, -8.0, 1.0, 20000L, 600000L, true, false);
        SportCockpitTheme tNight = SportCockpitTheme.resolve(bus, 20100L, 0xFF0000FF, false, false);
        check(tNight.night && "SOLAR".equals(tNight.dayNightSource) && tNight.accent == 0xFFFF0033, "Sport+ Solar Night");

        bus.publish(TelemetrySample.CH_SOLAR_ELEVATION, TelemetrySample.SRC_NATIVE_OEM, 15.0, 1.0, 20200L, 600000L, true, false);
        SportCockpitTheme tDay = SportCockpitTheme.resolve(bus, 20300L, 0xFF0000FF, true, true);
        check(!tDay.night && "SOLAR".equals(tDay.dayNightSource), "Solar Day overrides fallback");

        // Unreliable solar falls back to LCD
        bus.publish(TelemetrySample.CH_SOLAR_ELEVATION, TelemetrySample.SRC_NATIVE_OEM, -15.0, 0.0, 20400L, 600000L, true, false);
        SportCockpitTheme tFallback = SportCockpitTheme.resolve(bus, 20500L, 0xFF0000FF, false, true);
        check(!tFallback.night && "LCD".equals(tFallback.dayNightSource), "Unreliable solar must fall back to LCD");

        // 6a. An unreadable dial must clear the previous mode instead of keeping a wrong one
        NativeOemTelemetryProvider.onIdsModeObserved(bus, TelemetrySample.IDS_SPORT, 21000L);
        NativeOemTelemetryProvider.onIdsModeUnreadable(bus, 21100L);
        check(!bus.resolveReal(TelemetrySample.CH_IDS_MODE, 21100L).isUsable(21100L), "stale IDS mode must clear");
        NativeOemTelemetryProvider.onIdsModeObserved(bus, TelemetrySample.IDS_SPORT_PLUS, 21200L);

        // 6b. IDS Theme Sync OFF & Auto Day/Night OFF respect Cockpit Menu switches
        SportCockpitTheme.idsThemeSyncEnabled = false;
        SportCockpitTheme.autoDayNightEnabled = false;
        bus.publish(TelemetrySample.CH_SOLAR_ELEVATION, TelemetrySample.SRC_NATIVE_OEM, 25.0, 1.0, 20600L, 600000L, true, false);
        SportCockpitTheme tManual = SportCockpitTheme.resolve(bus, 20700L, 0xFF00AAFF, false, false);
        check(tManual.accent == 0xFF00AAFF && tManual.night && "MANUAL".equals(tManual.dayNightSource),
            "Disabling IDS sync & Auto Day/Night must preserve user accent and manual night mode");
        SportCockpitTheme.idsThemeSyncEnabled = true;
        SportCockpitTheme.autoDayNightEnabled = true;

        // 6c. Per-category Reset to Default keys: disjoint & NEVER touch profiles, wallpapers, config or pairings
        java.util.Set<String> allReset = new java.util.HashSet<String>();
        for (int cat = 0; cat <= 5; cat++) {
            String[] rk = CockpitLogic.categoryResetKeys(cat);
            if (cat < 5) check(rk.length > 0, "Category " + cat + " must define reset keys");
            else check(rk.length == 0, "System category has no user prefs to reset");
            for (int j = 0; j < rk.length; j++) {
                String k = rk[j];
                check(allReset.add(k), "Duplicate reset key across categories: " + k);
                check(!k.contains("driver") && !k.contains("config") && !k.contains("pair") && !k.contains("safety"),
                    "Reset key must NEVER touch profiles/config/pairings/safety: " + k);
            }
        }

        // 7. OemNavInfoTelemetryProvider direction, unit conversion & safe alert suppression
        check(OemNavInfoTelemetryProvider.directionNameToDegrees("NORTH") == 0d, "NORTH=0");
        check(OemNavInfoTelemetryProvider.directionNameToDegrees("SOUTHEAST") == 135d, "SE=135");
        check(OemNavInfoTelemetryProvider.directionNameToDegrees("NW") == 315d, "NW=315");
        check(OemNavInfoTelemetryProvider.directionNameToDegrees("INVALID") < 0d, "INVALID=-1");
        check(OemNavInfoTelemetryProvider.isKmhUnitName("KILOMETERS_PER_HOUR"), "KMH");
        check(!OemNavInfoTelemetryProvider.isKmhUnitName("MILES_PER_HOUR"), "MPH");
        check(OemNavInfoTelemetryProvider.convertSpeedLimit(100d, true, false) == 62, "100 km/h -> 62 mph");
        check(OemNavInfoTelemetryProvider.convertSpeedLimit(65d, false, true) == 105, "65 mph -> 105 km/h");
        check(OemNavInfoTelemetryProvider.convertSpeedLimit(0d, false, false) == 0, "0 -> invalid");
        check(OemNavInfoTelemetryProvider.convertSpeedLimit(-10d, false, false) == 0, "negative -> invalid");
        check(OemNavInfoTelemetryProvider.convertSpeedLimit(250d, false, false) == 0, ">200 -> invalid");

        bus.publish(TelemetrySample.CH_SPEED_LIMIT, TelemetrySample.SRC_NATIVE_OEM, 100d, 1d, 30000L, 60000L, true, false);
        TelemetrySample lim = bus.resolveReal(TelemetrySample.CH_SPEED_LIMIT, 30500L);
        check(lim.isUsable(30500L), "OEM speed limit usable");
        // 65 mph vs 100 km/h (62 mph) with margin 5 -> NOT over limit (65 <= 67)
        check(!OemNavInfoTelemetryProvider.isSpeedOverLimit(65, lim, false, 30500L, 5), "65 mph within 62+5 margin");
        // 70 mph vs 100 km/h (62 mph) with margin 5 -> OVER limit (70 > 67)
        check(OemNavInfoTelemetryProvider.isSpeedOverLimit(70, lim, false, 30500L, 5), "70 mph over 62+5 limit");
        // Stale sample (after 60s) -> MUST NEVER alert!
        check(!OemNavInfoTelemetryProvider.isSpeedOverLimit(95, lim, false, 95000L, 5), "Stale limit MUST NOT alert");
        // Unknown / invalid sample -> MUST NEVER alert!
        check(!OemNavInfoTelemetryProvider.isSpeedOverLimit(95, TelemetrySample.unavailable(TelemetrySample.CH_SPEED_LIMIT), false, 30500L, 5), "Unknown limit MUST NOT alert");
        // Parked / 0 mph -> MUST NEVER alert!
        check(!OemNavInfoTelemetryProvider.isSpeedOverLimit(0, lim, false, 30500L, 5), "0 mph MUST NOT alert");

        // 8. IEC 62106 FM RDS Decoder (Group 0A PS station name + Group 2A RT RadioText + PI reset)
        OemRadioTelemetryProvider.RdsDecoder rds = new OemRadioTelemetryProvider.RdsDecoder();
        rds.feedGroup(new int[] { 0x1234, 0x0000, 0x0000, ('A' << 8) | 'C' });
        rds.feedGroup(new int[] { 0x1234, 0x0001, 0x0000, ('U' << 8) | 'R' });
        rds.feedGroup(new int[] { 0x1234, 0x0002, 0x0000, ('A' << 8) | ' ' });
        rds.feedGroup(new int[] { 0x1234, 0x0003, 0x0000, ('F' << 8) | 'M' });
        check("ACURA FM".equals(rds.getStationName()), "RDS PS decoded: " + rds.getStationName());
        rds.feedGroup(new int[] { 0x1234, 0x2000, ('R' << 8) | 'D', ('X' << 8) | ' ' });
        rds.feedGroup(new int[] { 0x1234, 0x2001, ('T' << 8) | 'U', ('R' << 8) | 'B' });
        check("RDX TURB".equals(rds.getRadioText()), "RDS RT decoded: " + rds.getRadioText());
        // Tuning to new station PI 0x5678 clears old PS/RT automatically
        rds.feedGroup(new int[] { 0x5678, 0x0000, 0x0000, ('J' << 8) | 'Z' });
        check("JZ".equals(rds.getStationName()) && rds.getRadioText().isEmpty(), "PI change resets stale RDS");

        // 8b. SmartBox USB-only + Main Phone Wireless AA regression test (btLinks collision fix)
        java.util.LinkedHashMap<String, String> links = new java.util.LinkedHashMap<String, String>();
        links.put("SMARTBOX1", "AA:BB:CC:DD:EE:FF");
        links.put("PHONE1", "AA:BB:CC:DD:EE:FF");
        // Legacy duplicate link: Wireless.owner prefers main phone instead of returning null!
        String ownerMain = HondaPhonePolicy.Wireless.owner(links, "AA:BB:CC:DD:EE:FF", "PHONE1");
        check("PHONE1".equals(ownerMain), "Legacy duplicate btLinks must prefer main phone, got: " + ownerMain);
        check(HondaPhonePolicy.Wireless.allowed(ownerMain, "SMARTBOX1"), "Main phone must remain allowed when SmartBox is USB-only");
        // Two non-main ambiguous devices still safely return null
        check(HondaPhonePolicy.Wireless.owner(links, "AA:BB:CC:DD:EE:FF", "OTHER") == null, "Non-main ambiguous link stays null");
        // withUniqueLink deduplicates by BT MAC so a second device never leaves stale duplicate
        java.util.LinkedHashMap<String, String> dedup = HondaPhonePolicy.Wireless.withUniqueLink(links, "PHONE1", "AA:BB:CC:DD:EE:FF");
        check(dedup.size() == 1 && "AA:BB:CC:DD:EE:FF".equals(dedup.get("PHONE1")), "withUniqueLink must strip stale duplicate MAC");
        // withoutSerial frees the phone BT MAC when SmartBox is switched to USB-only
        java.util.LinkedHashMap<String, String> onlySmart = new java.util.LinkedHashMap<String, String>();
        onlySmart.put("SMARTBOX1", "AA:BB:CC:DD:EE:FF");
        java.util.LinkedHashMap<String, String> unlinked = HondaPhonePolicy.Wireless.withoutSerial(onlySmart, "SMARTBOX1");
        check("PHONE1".equals(HondaPhonePolicy.Wireless.owner(unlinked, "AA:BB:CC:DD:EE:FF", "PHONE1")),
            "Unlinking USB-only SmartBox must allow main phone to bootstrap wireless AA");

        System.out.println("PASS: Sport Cockpit TelemetryBus, OEM SpeedLimit units/staleness/alerts, RDS decoder, SmartBox/Wireless AA policy, fallback, interpolation & Solar/IDS themes");
    }
}
"""

with tempfile.TemporaryDirectory() as work:
    tf = Path(work) / 'TestSportTelemetry.java'
    tf.write_text(test_java)
    sources = [
        src_dir / 'TelemetrySample.java',
        src_dir / 'TelemetryProvider.java',
        src_dir / 'PerformanceTelemetryLogic.java',
        src_dir / 'TelemetryBus.java',
        src_dir / 'NativeOemTelemetryProvider.java',
        src_dir / 'OemNavInfoTelemetryProvider.java',
        src_dir / 'OemRadioTelemetryProvider.java',
        src_dir / 'NightModeWatcher.java',
        src_dir / 'SportCockpitTheme.java',
        src_dir / 'CockpitLogic.java',
        src_dir / 'HondaPhonePolicy.java',
        tf,
    ]
    subprocess.run([
        jdk / 'javac', '-encoding', 'UTF-8', '-source', '7', '-target', '7',
        '-nowarn', '-Xlint:-options', '-cp', str(android_jar), '-d', work,
        *[str(s) for s in sources],
    ], check=True)
    subprocess.run([jdk / 'java', '-cp', f'{work}:{android_jar}', 'com.rdx.fullscreen.usbhelper.TestSportTelemetry'], check=True)
