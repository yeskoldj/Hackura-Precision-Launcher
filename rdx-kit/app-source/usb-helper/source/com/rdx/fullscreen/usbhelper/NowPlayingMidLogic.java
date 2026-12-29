package com.rdx.fullscreen.usbhelper;

/**
 * Pure Java state, priority, progress, formatting, and anti-flicker change tracking
 * for the Acura 120x120 OEM Now Playing MID mode (suggested by Jono).
 * Zero Android framework dependencies so every invariant is host-JVM tested.
 */
final class NowPlayingMidLogic {
    /** Extended Cluster MID mode ID (0=Off, 1..4 standard gauges, 5..7 Sport MID, 8=Now Playing). */
    static final int MID_NOW_PLAYING = 8;

    /** Display styles for Now Playing MID (persisted independently per driver profile). */
    static final int STYLE_MEDIA_ONLY = 0;   // Artwork, song title, artist & playback progress
    static final int STYLE_MEDIA_SPEED = 1;  // Media info + live digital speed (MPH / KM/H)
    static final int STYLE_MEDIA_ROAD = 2;   // Media info + verified OEM speed limit when available

    static final int STATE_STOPPED = 0;
    static final int STATE_PLAYING = 1;
    static final int STATE_PAUSED = 2;

    /** Quantize progress bar to 5% steps (20 buckets) to prevent unnecessary MID redraws. */
    static final int PROGRESS_BUCKETS = 20;
    /** Clean readable character width on Honda's native OEM MID top text line. */
    static final int STREET_WINDOW = 18;
    /** Dwell time per page when cleanly alternating Song Title <-> Artist on Honda's static MID line. */
    static final long PAGE_DWELL_MS = 3500L;

    private NowPlayingMidLogic() { }

    static boolean isNowPlayingMode(int mode) {
        return mode == MID_NOW_PLAYING;
    }

    static int normalizeStyle(int style) {
        return (style < STYLE_MEDIA_ONLY || style > STYLE_MEDIA_ROAD) ? STYLE_MEDIA_ONLY : style;
    }

    static String styleLabel(int style) {
        switch (normalizeStyle(style)) {
            case STYLE_MEDIA_SPEED: return "Media + Speed";
            case STYLE_MEDIA_ROAD: return "Media + Road Info";
            default: return "Media Only";
        }
    }

    /** Active turn-by-turn navigation ALWAYS takes priority over Now Playing MID. */
    static boolean shouldRenderNowPlaying(int clusterMode, boolean aaNavActive) {
        return clusterMode == MID_NOW_PLAYING && !aaNavActive;
    }

    /** Maps AA MediaPlaybackStatus wire values to STATE_STOPPED / STATE_PLAYING / STATE_PAUSED. */
    static int mapAaPlaybackState(int aaWireState) {
        // MediaPlaybackStatus.PLAYING == 2, PAUSED == 3, STOPPED == 1 (in AA protocol)
        if (aaWireState == 2) return STATE_PLAYING;
        if (aaWireState == 3) return STATE_PAUSED;
        return STATE_STOPPED;
    }

    static final class TrackInfo {
        final boolean active;
        final int state;
        final String song;
        final String artist;
        final String album;
        final String source;
        final int durationSec;
        final int positionSec;
        final long updatedAtMs;
        final int artToken;

        static final TrackInfo EMPTY = new TrackInfo(false, STATE_STOPPED, "", "", "", "", 0, -1, 0L, 0);

        TrackInfo(boolean active, int state, String song, String artist, String album, String source,
                  int durationSec, int positionSec, long updatedAtMs, int artToken) {
            this.active = active;
            this.state = state;
            this.song = clean(song);
            this.artist = clean(artist);
            this.album = clean(album);
            this.source = clean(source);
            this.durationSec = Math.max(0, durationSec);
            this.positionSec = positionSec;
            this.updatedAtMs = updatedAtMs;
            this.artToken = artToken;
        }

        boolean isPlaying() { return active && state == STATE_PLAYING; }
        boolean isPaused() { return active && state == STATE_PAUSED; }

        /**
         * Returns playback progress in [0.0, 1.0], or -1.0f when track duration or position is
         * unavailable (e.g. live radio/streams) so fake progress is never rendered.
         */
        float progressFraction(long nowMs) {
            if (!active || durationSec <= 0 || positionSec < 0) return -1f;
            double elapsedSec = 0d;
            if (state == STATE_PLAYING && updatedAtMs > 0L && nowMs > updatedAtMs) {
                elapsedSec = (nowMs - updatedAtMs) / 1000.0d;
            }
            double cur = Math.max(0d, Math.min((double) durationSec, positionSec + elapsedSec));
            return (float) (cur / (double) durationSec);
        }

        /** Quantized 0..20 progress bucket, or -1 when progress is unavailable. */
        int progressBucket(long nowMs) {
            float f = progressFraction(nowMs);
            if (f < 0f) return -1;
            return Math.max(0, Math.min(PROGRESS_BUCKETS, Math.round(f * PROGRESS_BUCKETS)));
        }

        /** Clean display artist (falls back to album or app source name if artist is blank). */
        String displayArtist() {
            if (!artist.isEmpty()) return artist;
            if (!album.isEmpty()) return album;
            return source;
        }

        /** Short source badge for artwork fallback (e.g. SPOTIFY, YOUTUBE, PLEX, AUDIO). */
        String shortSourceBadge() {
            String s = source.toUpperCase(java.util.Locale.US);
            if (s.contains("SPOTIFY")) return "SPOTIFY";
            if (s.contains("YT MUSIC")) return "YT MUSIC";
            if (s.contains("YOUTUBE")) return "YOUTUBE";
            if (s.contains("PLEX")) return "PLEX";
            if (s.contains("NETFLIX")) return "NETFLIX";
            if (s.contains("SOUNDCLOUD")) return "SOUNDCLOUD";
            if (s.contains("TWITCH")) return "TWITCH";
            if (!s.isEmpty() && !"HACKURA".equals(s)) return trimText(s, 10);
            return "MEDIA";
        }
    }

    /**
     * Thread-safe media source arbiter for Android Auto + Precision Car Browser apps
     * (Spotify, YouTube, YT Music, Plex, etc.). Active Car Browser playback takes priority
     * while active and cleanly restores Android Auto metadata when stopped.
     */
    static final class MediaStateStore {
        private TrackInfo aa = TrackInfo.EMPTY;
        private TrackInfo car = TrackInfo.EMPTY;
        private boolean carActive = false;

        synchronized void updateAaState(int state, int positionSec, String source, long nowMs) {
            String src = clean(source).isEmpty() ? aa.source : clean(source);
            boolean hasTrack = !aa.song.isEmpty() && state != STATE_STOPPED;
            int pos = positionSec >= 0 ? positionSec : aa.positionSec;
            aa = new TrackInfo(hasTrack, state, aa.song, aa.artist, aa.album, src,
                aa.durationSec, pos, nowMs, aa.artToken);
            if (carActive && state == STATE_PLAYING && car.state != STATE_PLAYING) {
                carActive = false;
            }
        }

        synchronized void updateAaMetadata(String song, String album, String artist,
                                           int durationSec, int artToken, long nowMs) {
            String s = clean(song);
            boolean hasTrack = !s.isEmpty();
            int st = aa.state == STATE_STOPPED && hasTrack ? STATE_PLAYING : aa.state;
            int pos = (s.equals(aa.song) && aa.positionSec >= 0) ? aa.positionSec : 0;
            aa = new TrackInfo(hasTrack, hasTrack ? st : STATE_STOPPED, s, artist, album,
                aa.source.isEmpty() ? "Android Auto" : aa.source,
                Math.max(0, durationSec), hasTrack && durationSec > 0 ? pos : -1, nowMs, artToken);
        }

        synchronized void clearAa() {
            aa = TrackInfo.EMPTY;
        }

        synchronized void updateCarMedia(String song, String album, String artist, String source,
                                         int state, int durationSec, int positionSec,
                                         int artToken, long nowMs) {
            String s = clean(song);
            if (state == STATE_STOPPED || s.isEmpty()) {
                carActive = false;
                car = TrackInfo.EMPTY;
                return;
            }
            String src = clean(source).isEmpty() ? "Hackura" : clean(source);
            String art = clean(artist).isEmpty() ? src : clean(artist);
            car = new TrackInfo(true, state, s, art, album, src,
                Math.max(0, durationSec), positionSec, nowMs, artToken);
            carActive = true;
        }

        synchronized void clearCarMedia() {
            carActive = false;
            car = TrackInfo.EMPTY;
        }

        synchronized boolean isCarActive() {
            return carActive && car.active;
        }

        synchronized TrackInfo activeTrack() {
            if (carActive && car.active) return car;
            if (aa.active) return aa;
            return TrackInfo.EMPTY;
        }
    }

    /**
     * Full combined song + artist identity key for resetting page alternation on track change.
     */
    static String fullMediaLine(TrackInfo track) {
        if (track == null || !track.active || track.song.isEmpty()) return "";
        String artist = track.displayArtist();
        if (!artist.isEmpty() && !artist.equalsIgnoreCase(track.song)) {
            return track.song + " - " + artist;
        }
        return track.song;
    }

    /** True when the track has a distinct Artist page to alternate cleanly with Song Title. */
    static boolean hasAlternatingPages(TrackInfo track) {
        if (track == null || !track.active || track.song.isEmpty()) return false;
        String artist = track.displayArtist();
        return !artist.isEmpty() && !artist.equalsIgnoreCase(track.song);
    }

    /** Trims cleanly at a word boundary when possible so Honda's static MID text never chops mid-word. */
    static String trimWord(String v, int maxLen) {
        String c = clean(v);
        if (c.length() <= maxLen || maxLen < 4) return c;
        int cut = c.lastIndexOf(' ', maxLen - 1);
        if (cut >= Math.max(4, maxLen / 2)) {
            return c.substring(0, cut).trim() + "\u2026";
        }
        return c.substring(0, maxLen - 1).trim() + "\u2026";
    }

    /**
     * Formats the Honda OEM MID top text line (Maneuver.setStreet) shown above the 120x120 bitmap.
     * Alternates cleanly between complete Song Title (page 0) and Artist (page 1) every 3.5s
     * instead of choppy character-stepping on Honda's static cluster text field.
     */
    static String formatStreetLine(TrackInfo track, int style, int speedVal, boolean kmh, int speedLimitVal) {
        return formatStreetLine(track, style, speedVal, kmh, speedLimitVal, 0);
    }

    static String formatStreetLine(TrackInfo track, int style, int speedVal, boolean kmh, int speedLimitVal, int pageIndex) {
        int s = normalizeStyle(style);
        if (track != null && track.active && !track.song.isEmpty()) {
            String artist = track.displayArtist();
            if (!artist.isEmpty() && !artist.equalsIgnoreCase(track.song) && (pageIndex & 1) == 1) {
                return trimWord(artist, STREET_WINDOW);
            }
            return trimWord(track.song, STREET_WINDOW);
        }
        if (s == STYLE_MEDIA_ROAD && speedLimitVal > 0) {
            return "LIMIT " + speedLimitVal + (kmh ? " KM/H" : " MPH");
        }
        if (s == STYLE_MEDIA_SPEED) {
            return Math.max(0, speedVal) + (kmh ? " KM/H" : " MPH") + " \u00B7 Media";
        }
        return "Now Playing";
    }

    /**
     * Minimal change signature driving HondaNavBridge MID refreshes.
     * Only includes values that visually affect the selected Now Playing style so unrelated
     * telemetry changes never cause flickering or unnecessary Binder/GPU work.
     */
    static String frameSignature(TrackInfo track, int style, int speedVal, boolean kmh,
                                 int speedLimitVal, boolean overLimit, int accent, int idsMode, long nowMs) {
        return frameSignature(track, style, speedVal, kmh, speedLimitVal, overLimit, accent, idsMode, nowMs, "");
    }

    static String frameSignature(TrackInfo track, int style, int speedVal, boolean kmh,
                                 int speedLimitVal, boolean overLimit, int accent, int idsMode, long nowMs, String streetText) {
        int s = normalizeStyle(style);
        TrackInfo t = track != null ? track : TrackInfo.EMPTY;
        int bucket = t.progressBucket(nowMs);
        StringBuilder sb = new StringBuilder(112);
        sb.append(s).append('|')
            .append(t.active ? 1 : 0).append('|')
            .append(t.state).append('|')
            .append(t.song).append('|')
            .append(t.displayArtist()).append('|')
            .append(t.artToken).append('|')
            .append(bucket).append('|')
            .append(accent).append('|')
            .append(idsMode).append('|')
            .append(streetText == null ? "" : streetText);
        if (s == STYLE_MEDIA_SPEED) {
            sb.append('|').append(Math.max(0, speedVal)).append('|').append(kmh ? 1 : 0);
        } else if (s == STYLE_MEDIA_ROAD) {
            sb.append('|').append(Math.max(0, speedLimitVal)).append('|').append(kmh ? 1 : 0)
                .append('|').append(overLimit ? 1 : 0);
        }
        return sb.toString();
    }

    static String clean(String v) {
        return v == null ? "" : v.trim();
    }

    static String trimText(String v, int maxLen) {
        String c = clean(v);
        if (c.length() <= maxLen || maxLen < 2) return c;
        return c.substring(0, maxLen - 1).trim() + "\u2026";
    }
}
