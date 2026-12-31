"""Host JVM + source invariant regression tests for Now Playing MID (suggested by Jono)."""
import subprocess, tempfile
from pathlib import Path

root = Path(__file__).resolve().parent.parent
jdk = root / 'rdx-kit/prereqs/jdk17/bin'
veh_src = root / 'rdx-kit/app-source/usb-helper/source/com/rdx/fullscreen/usbhelper'
ph_src = root / 'phone-app/src/com/ysk/hackuracast'

harness = r"""
package com.rdx.fullscreen.usbhelper;

public class CheckNowPlayingMid {
    static void expect(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    public static void main(String[] args) {
        // 1) Mode & style normalization + labels
        expect(NowPlayingMidLogic.isNowPlayingMode(NowPlayingMidLogic.MID_NOW_PLAYING), "mode 8 is Now Playing");
        expect(!NowPlayingMidLogic.isNowPlayingMode(1), "mode 1 is not Now Playing");
        expect(NowPlayingMidLogic.normalizeStyle(-1) == NowPlayingMidLogic.STYLE_MEDIA_ONLY, "neg style -> Media Only");
        expect(NowPlayingMidLogic.normalizeStyle(0) == NowPlayingMidLogic.STYLE_MEDIA_ONLY, "0 -> Media Only");
        expect(NowPlayingMidLogic.normalizeStyle(1) == NowPlayingMidLogic.STYLE_MEDIA_SPEED, "1 -> Media + Speed");
        expect(NowPlayingMidLogic.normalizeStyle(2) == NowPlayingMidLogic.STYLE_MEDIA_ROAD, "2 -> Media + Road Info");
        expect(NowPlayingMidLogic.normalizeStyle(99) == NowPlayingMidLogic.STYLE_MEDIA_ONLY, "out of range -> Media Only");
        expect("Media Only".equals(NowPlayingMidLogic.styleLabel(0)), "label 0");
        expect("Media + Speed".equals(NowPlayingMidLogic.styleLabel(1)), "label 1");
        expect("Media + Road Info".equals(NowPlayingMidLogic.styleLabel(2)), "label 2");

        // 2) Active navigation priority guard
        expect(NowPlayingMidLogic.shouldRenderNowPlaying(8, false), "renders when mode=8 and nav idle");
        expect(!NowPlayingMidLogic.shouldRenderNowPlaying(8, true), "active navigation MUST take priority");
        expect(!NowPlayingMidLogic.shouldRenderNowPlaying(1, false), "other modes do not render Now Playing");

        // 3) Source arbiter: Android Auto + Precision Car Browser (Spotify, YouTube, Plex)
        NowPlayingMidLogic.MediaStateStore store = new NowPlayingMidLogic.MediaStateStore();
        expect(!store.activeTrack().active, "initially idle");

        // AA starts playing
        store.updateAaMetadata("Blinding Lights", "After Hours", "The Weeknd", 200, 111, 1000L);
        store.updateAaState(NowPlayingMidLogic.STATE_PLAYING, 40, "Spotify", 1000L);
        NowPlayingMidLogic.TrackInfo t = store.activeTrack();
        expect(t.active && t.isPlaying(), "AA playing");
        expect("Blinding Lights".equals(t.song) && "The Weeknd".equals(t.artist), "AA metadata");
        expect(t.artToken == 111, "AA artwork token");

        // Progress calculation advances while playing & quantizes into 5% buckets
        float f0 = t.progressFraction(1000L);
        expect(Math.abs(f0 - 0.20f) < 0.01f, "40/200 = 0.20, got " + f0);
        expect(t.progressBucket(1000L) == 4, "bucket 4/20");
        float fLater = t.progressFraction(21000L); // +20s -> 60/200 = 0.30
        expect(Math.abs(fLater - 0.30f) < 0.01f, "60/200 = 0.30, got " + fLater);
        expect(t.progressBucket(21000L) == 6, "bucket 6/20");

        // Paused track holds progress steady (never drifts)
        store.updateAaState(NowPlayingMidLogic.STATE_PAUSED, 60, "Spotify", 21000L);
        NowPlayingMidLogic.TrackInfo paused = store.activeTrack();
        expect(paused.isPaused(), "AA paused");
        expect(Math.abs(paused.progressFraction(51000L) - 0.30f) < 0.005f, "paused progress must not drift");

        // Car Browser YouTube takes priority over AA
        store.updateCarMedia("NSX Type S Review", "", "Throttle House", "YouTube",
            NowPlayingMidLogic.STATE_PLAYING, 600, 120, 222, 30000L);
        expect(store.isCarActive(), "Car Browser active");
        expect("NSX Type S Review".equals(store.activeTrack().song), "YouTube song active");
        expect("YOUTUBE".equals(store.activeTrack().shortSourceBadge()), "YouTube badge");

        // Car Browser Plex with missing artist & live/unknown duration -> clean fallback, no fake progress
        store.updateCarMedia("Interstellar", "", "", "Plex",
            NowPlayingMidLogic.STATE_PLAYING, 0, 0, 0, 40000L);
        NowPlayingMidLogic.TrackInfo plex = store.activeTrack();
        expect("Plex".equals(plex.displayArtist()), "fallback artist = source");
        expect("PLEX".equals(plex.shortSourceBadge()), "Plex badge");
        expect(plex.progressFraction(45000L) < 0f && plex.progressBucket(45000L) == -1,
            "unknown duration must return -1 (no fake progress)");

        // Car Browser stops -> restores AA track cleanly
        store.clearCarMedia();
        expect(!store.isCarActive(), "Car Browser cleared");
        expect("Blinding Lights".equals(store.activeTrack().song), "AA restored after Car Browser stop");

        // AA clears -> clean idle fallback
        store.clearAa();
        expect(!store.activeTrack().active, "idle after both cleared");

        // 4) OEM MID top text line: clean 3.5s Song Title <-> Artist alternation (zero choppy char-stepping)
        NowPlayingMidLogic.TrackInfo sample = new NowPlayingMidLogic.TrackInfo(
            true, NowPlayingMidLogic.STATE_PLAYING, "Midnight City", "M83", "Hurry Up", "Spotify",
            244, 60, 1000L, 55);
        expect(NowPlayingMidLogic.hasAlternatingPages(sample), "distinct artist enables Song <-> Artist alternation");
        expect("Midnight City".equals(NowPlayingMidLogic.formatStreetLine(sample, 0, 65, false, 55, 0)), "page 0 = Song Title");
        expect("M83".equals(NowPlayingMidLogic.formatStreetLine(sample, 0, 65, false, 55, 1)), "page 1 = Artist");
        expect("Midnight City".equals(NowPlayingMidLogic.formatStreetLine(sample, 0, 65, false, 55, 2)), "page 2 returns to Song Title");
        // Long title trims cleanly on word boundary without mid-word chop
        NowPlayingMidLogic.TrackInfo longT = new NowPlayingMidLogic.TrackInfo(
            true, NowPlayingMidLogic.STATE_PLAYING, "2026 Acura RDX Type S Review", "Throttle House", "", "YouTube", 600, 10, 1000L, 1);
        String longP0 = NowPlayingMidLogic.formatStreetLine(longT, 0, 0, false, 0, 0);
        String longP1 = NowPlayingMidLogic.formatStreetLine(longT, 0, 0, false, 0, 1);
        expect(longP0.length() <= NowPlayingMidLogic.STREET_WINDOW && longP0.startsWith("2026 Acura RDX"), "clean word trim: " + longP0);
        expect("Throttle House".equals(longP1), "artist page intact: " + longP1);
        // Track without distinct artist stays static
        NowPlayingMidLogic.TrackInfo soloT = new NowPlayingMidLogic.TrackInfo(
            true, NowPlayingMidLogic.STATE_PLAYING, "Interstellar", "", "", "", 0, -1, 1000L, 0);
        expect(!NowPlayingMidLogic.hasAlternatingPages(soloT), "no artist -> static single page");
        expect("Now Playing".equals(NowPlayingMidLogic.formatStreetLine(NowPlayingMidLogic.TrackInfo.EMPTY, 0, 65, false, 0)), "idle media only");
        expect("65 MPH \u00B7 Media".equals(NowPlayingMidLogic.formatStreetLine(NowPlayingMidLogic.TrackInfo.EMPTY, 1, 65, false, 0)), "idle media+speed");
        expect("LIMIT 55 MPH".equals(NowPlayingMidLogic.formatStreetLine(NowPlayingMidLogic.TrackInfo.EMPTY, 2, 65, false, 55)), "idle media+road with valid limit");
        expect("Now Playing".equals(NowPlayingMidLogic.formatStreetLine(NowPlayingMidLogic.TrackInfo.EMPTY, 2, 65, false, 0)), "idle media+road fallback when limit unavailable");

        // 5) Anti-flicker change signature: style-scoped & bucket-quantized
        String sigMedia0 = NowPlayingMidLogic.frameSignature(sample, 0, 10, false, 55, false, 0xFFFF0033, 2, 1000L);
        String sigMedia1 = NowPlayingMidLogic.frameSignature(sample, 0, 72, false, 65, true, 0xFFFF0033, 2, 2000L);
        expect(sigMedia0.equals(sigMedia1), "Media Only signature must NOT churn on speed or road-limit changes");

        String sigSpd0 = NowPlayingMidLogic.frameSignature(sample, 1, 55, false, 0, false, 0xFFFF0033, 2, 1000L);
        String sigSpd1 = NowPlayingMidLogic.frameSignature(sample, 1, 56, false, 0, false, 0xFFFF0033, 2, 1000L);
        expect(!sigSpd0.equals(sigSpd1), "Media + Speed signature MUST update when speed changes");

        String sigRoad0 = NowPlayingMidLogic.frameSignature(sample, 2, 50, false, 55, false, 0xFFFF0033, 2, 1000L);
        String sigRoad1 = NowPlayingMidLogic.frameSignature(sample, 2, 53, false, 55, false, 0xFFFF0033, 2, 1000L);
        String sigRoad2 = NowPlayingMidLogic.frameSignature(sample, 2, 62, false, 55, true, 0xFFFF0033, 2, 1000L);
        expect(sigRoad0.equals(sigRoad1), "Media + Road Info must NOT flicker on minor speed jitter below limit");
        expect(!sigRoad1.equals(sigRoad2), "Media + Road Info MUST update when overLimit flips");

        // Theme & IDS sync change MUST update signature
        String sigTheme2 = NowPlayingMidLogic.frameSignature(sample, 0, 10, false, 55, false, 0xFF38BDF8, 2, 1000L);
        String sigIds2 = NowPlayingMidLogic.frameSignature(sample, 0, 10, false, 55, false, 0xFFFF0033, 3, 1000L);
        expect(!sigMedia0.equals(sigTheme2), "theme accent change must refresh MID");
        expect(!sigMedia0.equals(sigIds2), "IDS drive mode change must refresh MID");

        // 6) Multi-driver per-profile persistence keys
        String d1Style = CockpitLogic.key(0, "cluster_np_style");
        String d2Style = CockpitLogic.key(1, "cluster_np_style");
        String d3Style = CockpitLogic.key(2, "cluster_np_style");
        expect(!d1Style.equals(d2Style) && !d2Style.equals(d3Style), "cluster_np_style must be isolated per driver profile");
        boolean hasResetKey = false;
        for (String k : CockpitLogic.categoryResetKeys(2)) {
            if ("cluster_np_style".equals(k)) hasResetKey = true;
        }
        expect(hasResetKey, "Cluster & Sport reset must include cluster_np_style");

        // 7) Verify OEM speed limit safety (no fabricated telemetry)
        TelemetryBus bus = new TelemetryBus();
        bus.publish(TelemetrySample.CH_SPEED_LIMIT, TelemetrySample.SRC_NATIVE_OEM, 55d, 0d, 1000L, 5000L, true, false);
        TelemetrySample fresh = bus.resolveReal(TelemetrySample.CH_SPEED_LIMIT, 2000L);
        expect(fresh != null && fresh.isUsable(2000L) && OemNavInfoTelemetryProvider.convertSpeedLimit(fresh.value, fresh.value2 >= 0.5d, false) == 55,
            "fresh OEM speed limit must resolve to 55 MPH");
        expect(!fresh.isUsable(20000L), "stale OEM speed limit must not be usable");
        TelemetryBus simBus = new TelemetryBus();
        simBus.publish(TelemetrySample.CH_SPEED_LIMIT, TelemetrySample.SRC_OBD_SIM, 55d, 0d, 10000L, 5000L, true, true);
        TelemetrySample simReal = simBus.resolveReal(TelemetrySample.CH_SPEED_LIMIT, 11000L);
        expect(simReal == null || !simReal.isUsable(11000L) || !OemNavInfoTelemetryProvider.isSpeedOverLimit(70, simReal, false, 11000L, 2),
            "simulated speed limit must never appear as real OEM data");
    }
}
"""

android_jar = root / 'rdx-kit/prereqs/android-sdk/platforms/android-33/android.jar'
with tempfile.TemporaryDirectory() as work:
    f = Path(work) / 'CheckNowPlayingMid.java'
    f.write_text(harness)
    subprocess.run([
        str(jdk / 'javac'), '-nowarn', '-Xlint:-options', '-cp', str(android_jar), '-d', work,
        str(veh_src / 'NowPlayingMidLogic.java'),
        str(veh_src / 'CockpitLogic.java'),
        str(veh_src / 'TelemetrySample.java'),
        str(veh_src / 'TelemetryProvider.java'),
        str(veh_src / 'PerformanceTelemetryLogic.java'),
        str(veh_src / 'TelemetryBus.java'),
        str(veh_src / 'OemNavInfoTelemetryProvider.java'),
        str(f),
    ], check=True)
    subprocess.run([str(jdk / 'java'), '-cp', f'{work}:{android_jar}', 'com.rdx.fullscreen.usbhelper.CheckNowPlayingMid'], check=True)

# Source wiring & safety invariants
bridge_txt = (veh_src / 'HondaNavBridge.java').read_text()
prov_txt = (veh_src / 'HondaNavProviderService.java').read_text()
clv_txt = (veh_src / 'CarLauncherView.java').read_text()
aa_txt = (veh_src / 'AaSessionService.java').read_text()
ov_txt = (veh_src / 'AaOverlayService.java').read_text()
cb_txt = (ph_src / 'CarBrowserPresentation.java').read_text()
tour_txt = (veh_src / 'CoachTourLogic.java').read_text()

assert 'MID_NOW_PLAYING' in bridge_txt and 'notifyMediaChanged()' in bridge_txt
assert 'wantedGaugeMode <= SportCockpitMidRenderer.MID_IDS_PERF_BAR' in bridge_txt, 'Now Playing must not run at 7.9 FPS Sport rate'
assert prov_txt.index('if (navActive)') < prov_txt.index('MID_NOW_PLAYING'), 'Active navigation must take priority in 0x0c provider'
assert '"Now Playing", "cluster_np_pick:"' in clv_txt and 'Media Only' in clv_txt and 'Media + Speed' in clv_txt and 'Media + Road Info' in clv_txt
assert 'Jono' not in clv_txt, 'Cockpit Menu UI should stay clean without personal credits'
assert 'NowPlayingMidRenderer.updateAaState' in aa_txt and 'NowPlayingMidRenderer.updateAaMetadata' in aa_txt
assert 'NowPlayingMidRenderer.updateCarMedia' in ov_txt and 'NowPlayingMidRenderer.clearCarMedia' in ov_txt
assert 'ms.artwork' in cb_txt and 'fetchArtworkAsync' in cb_txt, 'Car Browser artwork extraction missing'
assert 'veh_now_playing_mid' in tour_txt and 'Jono' not in tour_txt, 'Interactive Feature Tour Now Playing tip missing or noisy'

print('PASS: Now Playing MID (3 display styles, AA + Car Browser Spotify/YouTube/Plex, progress, OEM speed limit safety, nav priority, anti-flicker & multi-driver)')
