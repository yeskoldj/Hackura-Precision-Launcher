package com.rdx.fullscreen.usbhelper;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.service.media.MediaBrowserService;
import android.util.Log;
import java.util.ArrayList;
import java.util.List;

/**
 * Honda audio source (T39 v2, on by default since T70). Honda discovers any
 * android.media.browse.MediaBrowserService and indexes sources at install and at boot. Its boot-time
 * probe arrives before any AA session, so whether we answer is decided by the SAVED setting (T60
 * read the per-session snapshot, answered "off" at boot and dropped out of Honda's list). While AA
 * runs, Honda's next/previous are forwarded to the phone as media keys 87/88. T72 (switch): track
 * info from the phone's media-status service is copied into this session, the same keys the stock
 * head-unit app sets, so Honda's own screens can show it.
 */
public final class AaMediaSourceService extends MediaBrowserService {
    private static final String TAG = "RDX.MEDIASRC";
    /** Honda's media-session metadata key for the source name (stock GalMediaSessionService). */
    private static final String HONDA_SOURCE_NAME = "com.honda.auto.msm.metadata.SOURCE_NAME";
    private static final int MAX_ART_BYTES = 2 * 1024 * 1024, MAX_ART_PX = 512;
    private MediaSession session;
    private static volatile AaMediaSourceService instance;
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    /** Last phone-reported state (MediaPlaybackStatus wire value), -1 = none this session. */
    private int phoneState = -1;
    private long positionMs = PlaybackState.PLAYBACK_POSITION_UNKNOWN;
    private String aaSong = "", aaAlbum = "", aaArtist = "";
    private Bitmap aaArt = null;
    private int aaDuration = 0;

    /** Car Browser media metadata (YouTube, Spotify, Plex, etc.) forwarded to the OEM MID/HUD. */
    private static volatile boolean carActive = false;
    private static volatile String carSong = "", carAlbum = "", carArtist = "", carSource = "Hackura";
    private static volatile int carState = com.google.android.projection.protocol.MediaPlaybackStatus.STOPPED;
    private static volatile int carDuration = 0;
    private static volatile long carPositionMs = PlaybackState.PLAYBACK_POSITION_UNKNOWN;

    /** Optional experimental Sport Cockpit Zona B right-side Now Playing graphic override (OFF by default; preserves AA media). */
    private static volatile Bitmap sportArt = null;
    private static volatile String sportTitle = "", sportSubtitle = "";

    /** Called by AaSessionService when AA starts or stops: state and activity follow the session. */
    static void sessionChanged() {
        final AaMediaSourceService s = instance;
        if (s == null) return;
        s.main.post(new Runnable() { public void run() {
            if (s.session == null) return;
            if (!AaSessionService.isRunning()) {
                s.phoneState = -1;
                s.positionMs = PlaybackState.PLAYBACK_POSITION_UNKNOWN;
                s.aaSong = ""; s.aaAlbum = ""; s.aaArtist = ""; s.aaArt = null; s.aaDuration = 0;
                if (!carActive) s.setBaseMetadata();
            }
            s.refreshSession();
            boolean live = enabledLive();
            Log.i(TAG, "MEDIASRC_SESSION_CHANGED live=" + live + " carActive=" + carActive + " switch=" + AaSessionService.flags().mediaSource);
            if (!AaSessionService.isRunning() && !carActive) s.stopSelf(); // T80: started for the session only; Honda's bind keeps it otherwise
        }});
    }

    /** T72: now-playing state from the phone (any thread). */
    static void phoneStatus(final int state, final int playbackSeconds) {
        final AaMediaSourceService s = instance;
        if (s == null) return;
        s.main.post(new Runnable() { public void run() {
            if (s.session == null) return;
            // The phone repeats this every second, and each one makes the car redraw its status bar and media card.
            // Android moves the position on by itself, so repeat it only on a change, a seek, or every few seconds.
            long now = android.os.SystemClock.elapsedRealtime();
            boolean repeat = !carActive && CockpitLogic.samePlayback(s.sentState, s.sentSeconds, now - s.sentAt, state, playbackSeconds,
                state == com.google.android.projection.protocol.MediaPlaybackStatus.PLAYING);
            if (!repeat) { s.sentState = state; s.sentSeconds = playbackSeconds; s.sentAt = now; }
            s.phoneState = state;
            s.positionMs = playbackSeconds >= 0 ? playbackSeconds * 1000L : PlaybackState.PLAYBACK_POSITION_UNKNOWN;
            if (carActive && state == com.google.android.projection.protocol.MediaPlaybackStatus.PLAYING
                    && carState != com.google.android.projection.protocol.MediaPlaybackStatus.PLAYING) {
                carActive = false;
            }
            if (!enabledLive() || repeat) return;
            s.refreshSession();
        }});
    }
    private int sentState = Integer.MIN_VALUE, sentSeconds;
    private long sentAt;

    /** T72: track metadata from the phone (any thread). Art is decoded off the main thread. */
    static void phoneMetadata(final String song, final String album, final String artist, final byte[] art, final int durationSeconds) {
        final AaMediaSourceService s = instance;
        if (s == null) return;
        Bitmap decoded = null;
        if (art != null && art.length > 0 && art.length <= MAX_ART_BYTES) {
            try {
                // Bound the decoded size, not just the compressed bytes: at most MAX_ART_PX on the long side.
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(art, 0, art.length, o);
                int sample = 1;
                while (Math.max(o.outWidth, o.outHeight) / sample > MAX_ART_PX) sample *= 2;
                o = new BitmapFactory.Options();
                o.inSampleSize = sample;
                decoded = BitmapFactory.decodeByteArray(art, 0, art.length, o);
            } catch (RuntimeException | OutOfMemoryError e) { decoded = null; }
        }
        final Bitmap bitmap = decoded;
        s.main.post(new Runnable() { public void run() {
            if (s.session == null) return;
            s.aaSong = song == null ? "" : song;
            s.aaAlbum = album == null ? "" : album;
            s.aaArtist = artist == null ? "" : artist;
            s.aaArt = bitmap;
            s.aaDuration = durationSeconds;
            if (!enabledLive() || carActive) return;
            s.applyAaMetadata();
            Log.i(TAG, "MEDIASRC_METADATA titleLen=" + s.aaSong.length() + " art=" + (bitmap != null) + " durationS=" + durationSeconds);
        }});
    }

    /** Car Browser media metadata (YouTube, Spotify, Plex, etc.): publishes to Honda's MediaSession (MID + HUD). */
    static void carMedia(final android.content.Context ctx, final String song, final String album, final String artist,
            final String source, final int state, final int durationSeconds, final int positionSeconds) {
        if (ctx == null || !AppSettings.feature(ctx, AppSettings.MEDIA_SOURCE)) return;
        final String t = song == null ? "" : song.trim();
        if (t.isEmpty() || state == com.google.android.projection.protocol.MediaPlaybackStatus.STOPPED) {
            clearCarMedia();
            return;
        }
        carSong = t;
        carAlbum = album == null ? "" : album.trim();
        carArtist = artist == null ? "" : artist.trim();
        carSource = (source == null || source.trim().isEmpty()) ? "Hackura" : source.trim();
        carState = state;
        carDuration = Math.max(0, durationSeconds);
        carPositionMs = positionSeconds >= 0 ? positionSeconds * 1000L : PlaybackState.PLAYBACK_POSITION_UNKNOWN;
        carActive = true;
        final AaMediaSourceService s = instance;
        if (s == null) {
            try { ctx.startService(new android.content.Intent(ctx, AaMediaSourceService.class)); } catch (RuntimeException ignored) { }
            return;
        }
        s.main.post(new Runnable() { public void run() {
            if (s.session == null) return;
            s.refreshSession();
            Log.i(TAG, "MEDIASRC_CAR_MEDIA source=" + carSource + " titleLen=" + carSong.length() + " state=" + carState);
        }});
    }

    /** Clears Car Browser override and restores Android Auto's cached track (if any). */
    static void clearCarMedia() {
        if (!carActive) return;
        carActive = false;
        carSong = ""; carAlbum = ""; carArtist = ""; carSource = "Hackura";
        carState = com.google.android.projection.protocol.MediaPlaybackStatus.STOPPED;
        carDuration = 0;
        carPositionMs = PlaybackState.PLAYBACK_POSITION_UNKNOWN;
        final AaMediaSourceService s = instance;
        if (s == null) return;
        s.main.post(new Runnable() { public void run() {
            if (s.session == null) return;
            s.refreshSession();
            if (!AaSessionService.isRunning() && !carActive) s.stopSelf();
        }});
    }

    /** Publishes a 512x512 Sport Cockpit graphic card to the Zona B Now Playing card (10.2" right side / Advance HUD; RDX Tech has no cluster Audio MID). */
    static void setSportAudioArt(final Bitmap art, final String title, final String subtitle) {
        sportArt = art;
        sportTitle = title == null ? "" : title;
        sportSubtitle = subtitle == null ? "" : subtitle;
        final AaMediaSourceService s = instance;
        if (s == null) return;
        s.main.post(new Runnable() { public void run() { s.refreshSession(); }});
    }

    /** Clears Sport Cockpit Zona B Now Playing graphic override and immediately restores normal AA/Car album art. */
    static void clearSportAudioArt() {
        if (sportArt == null && sportTitle.isEmpty()) return;
        sportArt = null;
        sportTitle = "";
        sportSubtitle = "";
        final AaMediaSourceService s = instance;
        if (s == null) return;
        s.main.post(new Runnable() { public void run() { s.refreshSession(); }});
    }

    private void applyAaMetadata() {
        if (session == null) return;
        if (sportArt != null) {
            MediaMetadata.Builder sb = new MediaMetadata.Builder()
                .putString(HONDA_SOURCE_NAME, "Hackura")
                .putString(MediaMetadata.METADATA_KEY_TITLE, sportTitle.isEmpty() ? aaSong : sportTitle)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, sportSubtitle.isEmpty() ? aaArtist : sportSubtitle)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, sportTitle.isEmpty() ? aaSong : sportTitle)
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, sportSubtitle.isEmpty() ? aaArtist : sportSubtitle)
                .putBitmap(MediaMetadata.METADATA_KEY_ART, sportArt)
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, sportArt);
            session.setMetadata(sb.build());
            return;
        }
        if (aaSong.isEmpty()) { setBaseMetadata(); return; }
        MediaMetadata.Builder b = new MediaMetadata.Builder()
            .putString(HONDA_SOURCE_NAME, "Hackura")
            .putString(MediaMetadata.METADATA_KEY_TITLE, aaSong)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, aaArtist)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, aaAlbum)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, aaSong)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, aaArtist);
        if (aaDuration > 0) b.putLong(MediaMetadata.METADATA_KEY_DURATION, aaDuration * 1000L);
        if (aaArt != null) b.putBitmap(MediaMetadata.METADATA_KEY_ART, aaArt).putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, aaArt);
        session.setMetadata(b.build());
    }

    private void applyCarMetadata() {
        if (session == null) return;
        MediaMetadata.Builder b = new MediaMetadata.Builder()
            .putString(HONDA_SOURCE_NAME, carSource)
            .putString(MediaMetadata.METADATA_KEY_TITLE, carSong)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, carArtist)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, carAlbum)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, carSong)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, carArtist);
        if (carDuration > 0) b.putLong(MediaMetadata.METADATA_KEY_DURATION, carDuration * 1000L);
        session.setMetadata(b.build());
    }

    private void refreshSession() {
        if (session == null) return;
        if (carActive) applyCarMetadata();
        else if (AaSessionService.isRunning()) applyAaMetadata();
        else setBaseMetadata();
        updateState();
        session.setActive(enabledLive());
    }

    @Override
    public void onCreate() {
        super.onCreate();
        session = new MediaSession(this, "Hackura");
        session.setFlags(MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS); // not media buttons: console keys already have their own path
        session.setCallback(new MediaSession.Callback() {
            @Override public void onSkipToNext() { if (button(AppSettings.BTN_SKIP, "next")) forward(87, "next"); }
            @Override public void onSkipToPrevious() { if (button(AppSettings.BTN_SKIP, "previous")) forward(88, "previous"); }
            // T80: Honda's play/pause (volume-knob press, steering-wheel power, Now Playing) go to the phone as
            // media play/pause keys, as the stock app does. Before T80 a knob press paused (focus loss) but never resumed.
            // Honda's long-seek sends Play on release, so the map-colours hold may resume paused music. Accepted (Codex
            // T110): that Play looks exactly like a knob/wheel resume, and no window can tell them apart.
            @Override public void onPlay() { if (button(AppSettings.BTN_PLAY, "play")) forward(126, "play"); }
            @Override public void onPause() { if (button(AppSettings.BTN_PLAY, "pause")) forward(127, "pause"); }
            @Override public void onPlayFromMediaId(String mediaId, Bundle extras) { if (button(AppSettings.BTN_PLAY, "play")) forward(126, "play"); }
        });
        // Honda's now-playing area opens this. Parked only: HondaStatusBar.bringActivityToForeground re-wraps it with
        // PendingIntent.getActivity (so it must stay an activity), and ActivityStackSupervisor refuses activities of
        // apps without AUTOMOTIVE_STATE_SERVICE (signature|system) while the car moves. HelperActivity restores AA.
        try {
            session.setSessionActivity(android.app.PendingIntent.getActivity(this, 0,
                new android.content.Intent(this, HelperActivity.class).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                android.app.PendingIntent.FLAG_UPDATE_CURRENT));
        } catch (RuntimeException e) { Log.w(TAG, "MEDIASRC_SESSION_ACTIVITY_FAILED " + e.getClass().getSimpleName()); }
        refreshSession();
        instance = this;
        setSessionToken(session.getSessionToken());
        Log.i(TAG, "MEDIASRC_CREATED saved=" + AppSettings.feature(this, AppSettings.MEDIA_SOURCE));
        // Honda binds this service at boot even when the boot broadcast never reaches us (T60).
        PersistentBootService.startOnce(this, "media-source-bind");
    }

    /** T80: started by AaSessionService when AA starts, or by Car Browser media, so the session outlives Honda's short binds. */
    @Override
    public int onStartCommand(android.content.Intent intent, int flags, int startId) {
        refreshSession();
        Log.i(TAG, "MEDIASRC_STARTED live=" + enabledLive() + " carActive=" + carActive);
        if (!AaSessionService.isRunning() && !carActive) stopSelf(startId);
        return START_NOT_STICKY;
    }

    private void setBaseMetadata() {
        if (session != null) session.setMetadata(new MediaMetadata.Builder().putString(HONDA_SOURCE_NAME, "Hackura")
            .putString(MediaMetadata.METADATA_KEY_TITLE, "Android Auto").build());
    }

    /** The uid must own the package, and the package must be a system app (Honda SystemUI/media services). */
    private boolean isSystemClient(String pkg, int uid) {
        try {
            String[] owned = getPackageManager().getPackagesForUid(uid);
            boolean owns = false;
            if (owned != null) for (String p : owned) if (p.equals(pkg)) owns = true;
            if (!owns) return false;
            int flags = getPackageManager().getApplicationInfo(pkg, 0).flags;
            return (flags & (android.content.pm.ApplicationInfo.FLAG_SYSTEM | android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
        } catch (Exception e) {
            return false;
        }
    }

    /** Active while AA runs with the audio source on, or while a Car Browser app is actively playing/paused. */
    static boolean enabledLive() { return (AaSessionService.isRunning() && AaSessionService.flags().mediaSource) || carActive; }

    /** While live: Car Browser state if active, else the phone's AA state (T72), else PLAYING. STOPPED otherwise. */
    private void updateState() {
        if (session == null) return;
        boolean live = enabledLive();
        int srcState = carActive ? carState : phoneState;
        long pos = carActive ? carPositionMs : positionMs;
        int state = !live ? PlaybackState.STATE_STOPPED
            : srcState == com.google.android.projection.protocol.MediaPlaybackStatus.PAUSED ? PlaybackState.STATE_PAUSED
            : srcState == com.google.android.projection.protocol.MediaPlaybackStatus.STOPPED ? PlaybackState.STATE_STOPPED
            : PlaybackState.STATE_PLAYING;
        session.setPlaybackState(new PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                | PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE)
            .setState(state, live ? pos : PlaybackState.PLAYBACK_POSITION_UNKNOWN, state == PlaybackState.STATE_PLAYING ? 1f : 0f)
            .build());
    }

    /** T120: the Buttons page can switch the wheel/knob mappings off. */
    private boolean button(String key, String what) {
        if (AppSettings.feature(this, key)) return true;
        Log.i(TAG, "MEDIASRC_" + what.toUpperCase() + " ignored: switched off in Buttons");
        return false;
    }

    private void forward(int key, String what) {
        updateState();
        if (!enabledLive()) { Log.i(TAG, "MEDIASRC_" + what.toUpperCase() + " ignored: switch off or no AA"); return; }
        if (carActive && AaOverlayService.sendCarMediaKey(key)) {
            Log.i(TAG, "MEDIASRC_" + what.toUpperCase() + " forwarded=carBrowser");
            return;
        }
        boolean sent = AaSessionService.sendMediaKey(key);
        Log.i(TAG, "MEDIASRC_" + what.toUpperCase() + " forwarded=" + sent);
    }

    @Override
    public BrowserRoot onGetRoot(String clientPackageName, int clientUid, Bundle rootHints) {
        boolean system = isSystemClient(clientPackageName, clientUid);
        boolean on = AppSettings.feature(this, AppSettings.MEDIA_SOURCE);
        boolean allowed = system && on;
        Log.i(TAG, "MEDIASRC_ROOT client=" + clientPackageName + " system=" + system + " saved=" + on + " allowed=" + allowed);
        if (!allowed) return null; // only Honda/system media browsers, and only while the saved setting is on
        updateState();
        return new BrowserRoot("aa_root", null);
    }

    @Override
    public void onLoadChildren(String parentId, Result<List<MediaBrowser.MediaItem>> result) {
        List<MediaBrowser.MediaItem> items = new ArrayList<MediaBrowser.MediaItem>();
        if (enabledLive()) items.add(new MediaBrowser.MediaItem(new MediaDescription.Builder().setMediaId("aa").setTitle("Android Auto").build(),
            MediaBrowser.MediaItem.FLAG_PLAYABLE));
        result.sendResult(items);
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        aaArt = null;
        sportArt = null;
        if (session != null) { session.setActive(false); session.release(); session = null; }
        Log.i(TAG, "MEDIASRC_DESTROYED");
        super.onDestroy();
    }
}
