"""Host regression tests for Quick Switcher, Side-Panel short/long presses, Warm Standby,
Split Screen restoration, phone disconnect/AA reconnect, driving safety, and settings persistence."""
import subprocess
import tempfile
from pathlib import Path

root = Path(__file__).resolve().parent.parent
src = root / 'rdx-kit/app-source/usb-helper/source/com/rdx/fullscreen/usbhelper'
jdk = root / 'rdx-kit/prereqs/jdk17/bin'

test_java = """
package com.rdx.fullscreen.usbhelper;
import java.util.*;

public class CheckQuickSwitcher {
    static void expect(boolean ok) {
        if (!ok) throw new AssertionError("Assertion failed");
    }

    public static void main(String[] args) {
        // 1. Default mode & normalization (Hybrid default: short cycles Hackura screens, hold ~650ms opens Quick Switcher)
        expect(QuickSwitcherLogic.normalizeMode(-1) == QuickSwitcherLogic.MODE_HYBRID);
        expect(QuickSwitcherLogic.normalizeMode(0) == QuickSwitcherLogic.MODE_DIRECT);
        expect(QuickSwitcherLogic.normalizeMode(1) == QuickSwitcherLogic.MODE_QUICK_SWITCHER);
        expect(QuickSwitcherLogic.normalizeMode(2) == QuickSwitcherLogic.MODE_HYBRID);
        expect(QuickSwitcherLogic.normalizeMode(9) == QuickSwitcherLogic.MODE_HYBRID);
        expect(QuickSwitcherLogic.timeoutMs(QuickSwitcherLogic.TIMEOUT_OFF) == 0L);
        expect(QuickSwitcherLogic.timeoutMs(QuickSwitcherLogic.TIMEOUT_5S) == 5000L);
        expect(QuickSwitcherLogic.timeoutMs(QuickSwitcherLogic.TIMEOUT_8S) == 8000L);
        expect(QuickSwitcherLogic.timeoutMs(QuickSwitcherLogic.TIMEOUT_12S) == 12000L);
        expect(QuickSwitcherLogic.timeoutMs(QuickSwitcherLogic.TIMEOUT_20S) == 20000L);
        expect(QuickSwitcherLogic.timeoutMs(99) == 8000L);
        expect(QuickSwitcherLogic.normalizeOrder(0) == QuickSwitcherLogic.ORDER_RECENT);
        expect(QuickSwitcherLogic.normalizeOrder(1) == QuickSwitcherLogic.ORDER_FIXED);
        expect(QuickSwitcherLogic.normalizeOrder(7) == QuickSwitcherLogic.ORDER_RECENT);

        // 2. Hardware SidePanel short vs long press, Diagnostics 3-button combo immunity, canceled events
        HomeToggle.SidePanel sp = new HomeToggle.SidePanel();
        long hybridMs = QuickSwitcherLogic.sidePanelLongMs(QuickSwitcherLogic.MODE_HYBRID, true, false);
        long directMs = QuickSwitcherLogic.sidePanelLongMs(QuickSwitcherLogic.MODE_DIRECT, true, false);
        expect(hybridMs == HomeToggle.SidePanel.HYBRID_LONG_MS && hybridMs < directMs);
        expect(QuickSwitcherLogic.sidePanelLongMs(QuickSwitcherLogic.MODE_HYBRID, true, true) == HomeToggle.SidePanel.LONG_MS);

        // Short press in Hybrid (< 650ms) fires SHORT immediately on UP with zero delay
        expect(sp.onKey(HomeToggle.SidePanel.GUIDE, 0, 0, false, 0, hybridMs) == HomeToggle.SidePanel.NONE);
        expect(sp.onKey(HomeToggle.SidePanel.GUIDE, 1, 0, false, 180, hybridMs) == HomeToggle.SidePanel.SHORT);

        // Long press in Hybrid (>= 650ms alone) fires LONG immediately on hold timer or repeat, and UP does NOT double-fire
        expect(sp.onKey(HomeToggle.SidePanel.GUIDE, 0, 0, false, 0, hybridMs) == HomeToggle.SidePanel.NONE);
        expect(sp.isExclusiveGuideDown());
        expect(sp.fireHold()); // Handler timer fires at 650ms while user is still holding
        expect(!sp.fireHold()); // idempotent: never fires twice
        expect(sp.onKey(HomeToggle.SidePanel.GUIDE, 1, 0, false, 700, hybridMs) == HomeToggle.SidePanel.NONE); // release must NOT fire SHORT or LONG again

        // Repeat event also fires LONG once and suppresses UP
        expect(sp.onKey(HomeToggle.SidePanel.GUIDE, 0, 0, false, 0, hybridMs) == HomeToggle.SidePanel.NONE);
        expect(sp.onKey(HomeToggle.SidePanel.GUIDE, 0, 3, false, 680, hybridMs) == HomeToggle.SidePanel.LONG);
        expect(sp.onKey(HomeToggle.SidePanel.GUIDE, 1, 0, false, 800, hybridMs) == HomeToggle.SidePanel.NONE);

        // Long press without timer/repeat still fires LONG on release
        expect(sp.onKey(HomeToggle.SidePanel.GUIDE, 0, 0, false, 0, hybridMs) == HomeToggle.SidePanel.NONE);
        expect(sp.onKey(HomeToggle.SidePanel.GUIDE, 1, 0, false, 700, hybridMs) == HomeToggle.SidePanel.LONG);

        // Canceled release fires NONE (never triggers duplicate or stray action)
        expect(sp.onKey(HomeToggle.SidePanel.GUIDE, 0, 0, false, 0, hybridMs) == HomeToggle.SidePanel.NONE);
        expect(sp.onKey(HomeToggle.SidePanel.GUIDE, 1, 0, true, 900, hybridMs) == HomeToggle.SidePanel.NONE);

        // 3-button Diagnostics shortcut (another key held while GUIDE is held): NEVER exclusive, NEVER fires LONG or timer
        expect(sp.onKey(4, 0, 0, false, 0, hybridMs) == HomeToggle.SidePanel.NONE);
        expect(sp.onKey(HomeToggle.SidePanel.GUIDE, 0, 0, false, 0, hybridMs) == HomeToggle.SidePanel.NONE);
        expect(!sp.isExclusiveGuideDown());
        expect(!sp.fireHold());
        expect(sp.onKey(HomeToggle.SidePanel.GUIDE, 1, 0, false, 2000, hybridMs) == HomeToggle.SidePanel.SHORT);
        expect(sp.onKey(4, 1, 0, false, 2000, hybridMs) == HomeToggle.SidePanel.NONE);

        // 3. Side-panel action dispatch across Direct Cycle, Quick Switcher, Hybrid, open overlay & minimized
        expect(QuickSwitcherLogic.resolveSidePanel(QuickSwitcherLogic.MODE_DIRECT, false, false, false) == QuickSwitcherLogic.ACT_DIRECT_CYCLE);
        expect(QuickSwitcherLogic.resolveSidePanel(QuickSwitcherLogic.MODE_DIRECT, true, false, false) == QuickSwitcherLogic.ACT_OPEN_SETTINGS);
        expect(QuickSwitcherLogic.resolveSidePanel(QuickSwitcherLogic.MODE_QUICK_SWITCHER, false, false, false) == QuickSwitcherLogic.ACT_OPEN_SWITCHER);
        expect(QuickSwitcherLogic.resolveSidePanel(QuickSwitcherLogic.MODE_QUICK_SWITCHER, true, false, false) == QuickSwitcherLogic.ACT_OPEN_SETTINGS);
        expect(QuickSwitcherLogic.resolveSidePanel(QuickSwitcherLogic.MODE_HYBRID, false, false, false) == QuickSwitcherLogic.ACT_DIRECT_CYCLE);
        expect(QuickSwitcherLogic.resolveSidePanel(QuickSwitcherLogic.MODE_HYBRID, true, false, false) == QuickSwitcherLogic.ACT_OPEN_SWITCHER);
        // Subsequent short presses while Quick Switcher is open advance selection regardless of mode
        expect(QuickSwitcherLogic.resolveSidePanel(QuickSwitcherLogic.MODE_QUICK_SWITCHER, false, true, false) == QuickSwitcherLogic.ACT_ADVANCE_SWITCHER);
        expect(QuickSwitcherLogic.resolveSidePanel(QuickSwitcherLogic.MODE_HYBRID, false, true, false) == QuickSwitcherLogic.ACT_ADVANCE_SWITCHER);
        // Minimized overlay never opens switcher on short press; long press still opens Settings
        expect(QuickSwitcherLogic.resolveSidePanel(QuickSwitcherLogic.MODE_QUICK_SWITCHER, false, false, true) == QuickSwitcherLogic.ACT_NONE);
        expect(QuickSwitcherLogic.resolveSidePanel(QuickSwitcherLogic.MODE_HYBRID, true, false, true) == QuickSwitcherLogic.ACT_OPEN_SETTINGS);

        // 4. Driving safety: thumbnails strictly parked-only
        expect(QuickSwitcherLogic.allowThumbnails(true, false));
        expect(!QuickSwitcherLogic.allowThumbnails(true, true));
        expect(!QuickSwitcherLogic.allowThumbnails(false, false));
        expect(!QuickSwitcherLogic.allowThumbnails(false, true));

        // 5. Dynamic session list, Warm Standby MRU cap (max 4), deduplication, Split Screen & Phone disconnect
        QuickSwitcherLogic.SessionTracker tracker = new QuickSwitcherLogic.SessionTracker();
        tracker.recordScreen("aa");
        tracker.recordScreen("launcher");
        tracker.recordAppOpened(new QuickSwitcherLogic.WarmApp("youtube", "YouTube", "Video", "https://m.youtube.com/", "YT", 0xFFFF0000));
        tracker.recordAppOpened(new QuickSwitcherLogic.WarmApp("spotify", "Spotify", "Music", "https://open.spotify.com", "SP", 0xFF1DB954));
        tracker.recordAppOpened(new QuickSwitcherLogic.WarmApp("plex", "Plex", "Media", "https://app.plex.tv", "PX", 0xFFE5A00D));
        tracker.recordAppOpened(new QuickSwitcherLogic.WarmApp("netflix", "Netflix", "Video", "https://netflix.com", "NF", 0xFFE50914));
        tracker.recordAppOpened(new QuickSwitcherLogic.WarmApp("twitch", "Twitch", "Live", "https://m.twitch.tv", "TW", 0xFF7C3AED));
        // Bounded to MAX_WARM_APPS (4): oldest (YouTube) evicted cleanly
        expect(tracker.warmAppsSnapshot().size() == QuickSwitcherLogic.MAX_WARM_APPS);
        expect(tracker.warmAppsSnapshot().get(0).name.equals("Twitch"));

        // Duplicate URL open moves to front without creating duplicate session
        tracker.recordAppOpened(new QuickSwitcherLogic.WarmApp("plex", "Plex", "Media", "https://app.plex.tv/", "PX", 0xFFE5A00D));
        expect(tracker.warmAppsSnapshot().size() == QuickSwitcherLogic.MAX_WARM_APPS);
        expect(tracker.warmAppsSnapshot().get(0).name.equals("Plex"));

        // Active Split Screen + AA + Launcher + 4 Warm Standby apps (6 total in Fixed order, zero duplicates)
        List<QuickSwitcherLogic.SwitchItem> splitList = QuickSwitcherLogic.buildItems(
            true, true, CockpitLogic.SCREEN_SPLIT, true, tracker.activeAppUrl(),
            tracker.warmAppsSnapshot(), tracker.recentKeysSnapshot(), QuickSwitcherLogic.ORDER_FIXED);
        expect(splitList.size() == 7); // AA, Launcher, Split Screen, Plex(IN SPLIT), Twitch, Netflix, Spotify
        expect(splitList.get(0).kind == QuickSwitcherLogic.KIND_AA);
        expect(splitList.get(1).kind == QuickSwitcherLogic.KIND_LAUNCHER);
        expect(splitList.get(2).kind == QuickSwitcherLogic.KIND_SPLIT && splitList.get(2).active);
        expect(splitList.get(3).kind == QuickSwitcherLogic.KIND_ACTIVE_APP && splitList.get(3).badge.equals("IN SPLIT"));
        expect(splitList.get(4).kind == QuickSwitcherLogic.KIND_WARM_APP && splitList.get(4).badge.equals("WARM STANDBY"));

        // Recent (MRU) ordering places active item at index 0 and pre-selects index 1 (Windows Alt+Tab ergonomics)
        // With AA + warm apps active, Hackura's Split Screen (AA + APP) card is also offered for 1-click entry!
        List<QuickSwitcherLogic.SwitchItem> mruList = QuickSwitcherLogic.buildItems(
            true, true, CockpitLogic.SCREEN_VIDEO, false, tracker.activeAppUrl(),
            tracker.warmAppsSnapshot(), tracker.recentKeysSnapshot(), QuickSwitcherLogic.ORDER_RECENT);
        expect(mruList.size() == 7); // Plex(ACTIVE) + AA + Launcher + Split Screen (AA + APP) + 3 warm apps
        expect(mruList.get(0).active && mruList.get(0).title.equals("Plex"));
        int sel = QuickSwitcherLogic.initialSelection(mruList);
        expect(sel == 1 && !mruList.get(sel).active);

        // Rapid presses advance and wrap around cleanly
        for (int step = 0; step < mruList.size() * 2; step++) {
            int next = QuickSwitcherLogic.advanceSelection(sel, mruList.size());
            expect(next == (sel + 1) % mruList.size());
            sel = next;
        }

        // Phone disconnection: removes all Car Browser / Warm Standby / Split Screen cards immediately
        tracker.onPhoneDisconnected();
        List<QuickSwitcherLogic.SwitchItem> disconnectedList = QuickSwitcherLogic.buildItems(
            true, false, CockpitLogic.SCREEN_LAUNCHER, false, tracker.activeAppUrl(),
            tracker.warmAppsSnapshot(), tracker.recentKeysSnapshot(), QuickSwitcherLogic.ORDER_RECENT);
        expect(disconnectedList.size() == 2); // Only Precision Launcher + Android Auto!

        // Standalone launcher (AA disconnected): only Precision Launcher (no unavailable AA card!)
        List<QuickSwitcherLogic.SwitchItem> standaloneList = QuickSwitcherLogic.buildItems(
            false, false, CockpitLogic.SCREEN_LAUNCHER, false, "",
            tracker.warmAppsSnapshot(), tracker.recentKeysSnapshot(), QuickSwitcherLogic.ORDER_RECENT);
        expect(standaloneList.size() == 1 && standaloneList.get(0).kind == QuickSwitcherLogic.KIND_LAUNCHER);

        // AA reconnection restores AA card cleanly
        List<QuickSwitcherLogic.SwitchItem> reconnectedAa = QuickSwitcherLogic.buildItems(
            true, false, CockpitLogic.SCREEN_AUTO, false, "",
            tracker.warmAppsSnapshot(), tracker.recentKeysSnapshot(), QuickSwitcherLogic.ORDER_RECENT);
        expect(reconnectedAa.size() == 2 && reconnectedAa.get(0).kind == QuickSwitcherLogic.KIND_AA && reconnectedAa.get(0).active);

        // 6. Settings persistence & Controls category reset keys
        List<String> ctrlReset = Arrays.asList(CockpitLogic.categoryResetKeys(4));
        expect(ctrlReset.contains("side_btn_mode") && ctrlReset.contains("switcher_timeout")
            && ctrlReset.contains("switcher_thumbs") && ctrlReset.contains("switcher_order"));

        System.out.println("PASS: Quick Switcher (short/long/rapid presses, Warm Standby MRU, Split Screen, disconnect/reconnect, drive safety & reset keys)");
    }
}
"""

with tempfile.TemporaryDirectory() as work:
    f = Path(work) / 'CheckQuickSwitcher.java'
    f.write_text(test_java, encoding='utf-8')
    subprocess.run([
        jdk / 'javac', '--release', '7', '-nowarn', '-d', work,
        src / 'CockpitLogic.java', src / 'HomeToggle.java', src / 'QuickSwitcherLogic.java', f
    ], check=True)
    subprocess.run([jdk / 'java', '-cp', work, 'com.rdx.fullscreen.usbhelper.CheckQuickSwitcher'], check=True)

# Verify source wiring invariants across AaOverlayService, PermissionClickService, and CarLauncherView
overlay_txt = (src / 'AaOverlayService.java').read_text(encoding='utf-8')
perm_txt = (src / 'PermissionClickService.java').read_text(encoding='utf-8')
launcher_txt = (src / 'CarLauncherView.java').read_text(encoding='utf-8')
assert 'onObservedSidePanelLong' in perm_txt and 'sidePanelLongMs()' in perm_txt
assert 'shouldConsumeSidePanelKey()' in perm_txt and 'sidePanelHoldFire' in perm_txt
assert 'shouldConsumeSidePanelKey()' in overlay_txt and 'windowSidePanelHoldFire' in overlay_txt
assert 'QuickSwitcherOverlayView' in overlay_txt and 'dismissQuickSwitcher()' in overlay_txt
assert 'subHeader(panel, "SIDE PANEL BUTTON");' in launcher_txt
assert 'class QuickSwitcherPreviewView' in launcher_txt
assert 'switcher_reset' in launcher_txt
assert 'setting("side_btn_mode", QuickSwitcherLogic.MODE_HYBRID)' in launcher_txt
print('PASS: Quick Switcher source, solitary GUIDE consumption, hold timer & Cockpit Menu wiring invariants verified')
