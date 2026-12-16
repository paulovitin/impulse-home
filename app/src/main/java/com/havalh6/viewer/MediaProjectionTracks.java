package com.havalh6.viewer;

import android.os.Handler;
import android.os.SystemClock;

/** Serialized on the dashboard looper. A short CarPlay metadata gap is
 * common while changing tracks. A disconnect is immediately authoritative. */
final class MediaProjectionTracks {
    private static final long GRACE_MS = 4000;
    private final Handler handler;
    private final Runnable changed;
    private final Runnable expiry = () -> carPlay(null, true);
    private MediaTrack carPlay, center;
    private long lastValid;

    MediaProjectionTracks(Handler handler, Runnable changed) {
        this.handler = handler;
        this.changed = changed;
    }

    void mediaCenter(MediaTrack track) {
        if (center == null && track == null) return;
        center = track;
        changed.run();
    }

    void carPlay(MediaTrack track, boolean disconnected) {
        handler.removeCallbacks(expiry);
        if (track == null && carPlay == null) return;
        long now = SystemClock.elapsedRealtime();
        if (track == null && !disconnected) {
            long remaining = GRACE_MS - (now - lastValid);
            if (remaining > 0) {
                // A single blank can be the last message from the service.
                // Repeated blanks must not extend the original deadline.
                handler.postDelayed(expiry, remaining);
                return;
            }
        }
        carPlay = track;
        lastValid = track == null ? 0 : now;
        changed.run();
    }

    boolean hasAndroidAutoTrack() {
        return center != null && center.hasTrack() && "ANDROID AUTO".equals(center.appLabel);
    }

    boolean hasCarPlayTrack() {
        return carPlay != null && carPlay.hasTrack();
    }

    boolean carPlayPlaying() {
        return carPlay != null && carPlay.playing && carPlay.hasTrack();
    }

    MediaTrack winner(MediaTrack session) {
        return select(carPlay, center, session);
    }

    static MediaTrack select(MediaTrack carPlay, MediaTrack center, MediaTrack session) {
        // Keep the session as a fallback even when it only names the app.
        return prefer(carPlay, prefer(center, session));
    }

    private static MediaTrack prefer(MediaTrack projection, MediaTrack other) {
        if (projection == null || !projection.hasTrack()) return other;
        if (other == null) return projection;
        if (projection.playing != other.playing) return projection.playing ? projection : other;
        // A status or album alone must not displace an identified track while
        // metadata is in flight. Otherwise CarPlay wins, then MediaCenter.
        if (!projection.hasTrackDetails() && other.hasTrackDetails()) return other;
        return projection;
    }

    void clear() {
        handler.removeCallbacks(expiry);
        carPlay = center = null;
        lastValid = 0;
    }
}
