package com.havalh6.viewer;

import android.graphics.Bitmap;
import android.os.SystemClock;

/**
 * One now-playing snapshot, whatever produced it. The viewer reads three
 * sources that never overlap cleanly (MediaSession, the native MediaCenter
 * binder, the CarPlay binder), so {@link MediaNowPlaying} keeps the latest
 * track per source and picks a winner instead of letting them fight.
 */
final class MediaTrack {
    /** 120x90 gray frame YouTube returns when a quality doesn't exist; tiny square = app icon. */
    static Bitmap usableArt(Bitmap bmp) {
        if (bmp == null || bmp.isRecycled()) return null;
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        int max = Math.max(w, h);
        if (max < 48) return null;
        if (w <= 120 && h <= 90) return null;
        if (max < 96 && Math.abs(w - h) < 8) return null;
        return bmp;
    }

    /** Apps that publish a MediaSession (Spotify, YouTube, browsers…). */
    static final int SRC_SESSION = 1;
    /** com.beantechs.mediacenter — Android Auto audio and USB media. */
    static final int SRC_MEDIA_CENTER = 2;
    /** com.ts.carplay — iPhone projection. */
    static final int SRC_CARPLAY = 3;

    final int source;
    int mediaCenterSource;
    long projectionConnection;
    String packageName = "";
    String appLabel = "";
    String title = "";
    String artist = "";
    String album = "";
    long durationMs;
    long positionMs;
    /** elapsedRealtime when positionMs was sampled, so playback can be extrapolated. */
    long positionAtMs;
    float speed = 1f;
    boolean playing;
    /** Decoded artwork at the best resolution the source could give us. */
    Bitmap art;
    /** Stable identity for {@link #art} so the JPEG is only re-encoded on change. */
    String artKey = "";
    /** http(s) artwork to fetch when {@link #art} is null (YouTube thumbnails). */
    String remoteArtUrl = "";
    /**
     * Last resort for players that publish no artwork of any kind: look the
     * track up by name. Only YouTube needs this today.
     */
    String artSearchQuery = "";

    MediaTrack(int source) {
        this(source, SystemClock.elapsedRealtime());
    }

    MediaTrack(int source, long positionAtMs) {
        this.source = source;
        this.positionAtMs = positionAtMs;
    }

    /** Evidence for source selection while identifying metadata may still be in flight. */
    boolean hasTrack() {
        return playing || !album.isEmpty() || hasTrackDetails();
    }

    boolean hasTrackDetails() {
        return hasTransportMetadata(this) || art != null || !remoteArtUrl.isEmpty();
    }

    /** A player may disappear or lose its metadata between a tap and delivery.
     * Use the same requirement when publishing buttons and executing a command. */
    static boolean hasTransportMetadata(MediaTrack track) {
        return track != null && (!track.title.isEmpty() || !track.artist.isEmpty());
    }

    static float playbackSpeed(float value) {
        return value > 0 && !Float.isInfinite(value) ? value : 1f;
    }

    /** Position advanced to now, so the progress bar keeps moving between updates. */
    long currentPositionMs() {
        if (!playing) return positionMs;
        long pos = positionMs + (long) (Math.max(0, SystemClock.elapsedRealtime() - positionAtMs) * (double) speed);
        if (durationMs > 0) pos = Math.min(pos, durationMs);
        return pos;
    }
}
