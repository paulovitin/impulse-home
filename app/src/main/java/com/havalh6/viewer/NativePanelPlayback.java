package com.havalh6.viewer;

import org.json.JSONObject;

/** Metadata changes rebind visible cards. Position changes only repaint their readouts. */
final class NativePanelPlayback {
    enum Change { NONE, POSITION, METADATA }

    private static final String[] TRACK = {"title", "artist", "packageName"};
    private static final String[] FLAGS = {"playing", "hasTrack", "needsListener", "canLaunch"};
    private JSONObject metadata;
    private Object artwork;
    private long livePosition = -1;
    private long publishedPosition = -1;

    Change publish(JSONObject next, Object cover) {
        boolean sameTrack = sameTrack(metadata, next);
        boolean changed = artwork != cover || !sameMetadata(metadata, next, sameTrack);
        artwork = cover;
        metadata = next;
        long position = next == null ? -1 : next.optLong("positionMs", -1);
        // Artwork and play/pause may re-publish the same position as before. A
        // later explicit tick wins until the publisher reports a new position.
        if (sameTrack && next != null && (position < 0 || position == publishedPosition)) {
            return changed ? Change.METADATA : Change.NONE;
        }
        if (next != null) position = Math.max(0, position);
        publishedPosition = position;
        boolean moved = livePosition != position;
        livePosition = position;
        return changed ? Change.METADATA : moved ? Change.POSITION : Change.NONE;
    }

    private static boolean sameMetadata(JSONObject previous, JSONObject next, boolean sameTrack) {
        if (previous == next) return true;
        if (!sameTrack || previous.optLong("durationMs") != next.optLong("durationMs")
                || !text(previous, "appLabel").equals(text(next, "appLabel"))
                || !text(previous, "album").equals(text(next, "album"))) return false;
        for (String key : FLAGS) if (previous.optBoolean(key) != next.optBoolean(key)) return false;
        return true;
    }

    private static boolean sameTrack(JSONObject previous, JSONObject next) {
        if (previous == next) return true;
        if (previous == null || next == null) return false;
        if (hasTrack(previous, "", "") != hasTrack(next, "", "")) return false;
        for (String key : TRACK) if (!text(previous, key).equals(text(next, key))) return false;
        String album = text(previous, "album"), nextAlbum = text(next, "album");
        return album.isEmpty() || nextAlbum.isEmpty() || album.equals(nextAlbum);
    }

    private static String text(JSONObject value, String key) {
        return value.isNull(key) ? "" : value.optString(key);
    }

    boolean tick(String raw) {
        double value = NativePanelData.number(raw);
        if (!NativePanelData.finite(value) || metadata != null && !hasTrack(metadata, "", "")) return false;
        long position = Math.max(0, (long) value);
        if (livePosition == position) return false;
        livePosition = position;
        return true;
    }

    long position(long snapshot, long duration) {
        long position = livePosition >= 0 ? livePosition : Math.max(0, snapshot);
        return duration > 0 ? Math.min(position, duration) : position;
    }

    static boolean hasTrack(JSONObject payload, String fallbackTitle, String fallbackArtist) {
        if (payload != null) return !payload.optBoolean("needsListener")
                && (payload.optBoolean("hasTrack") || !text(payload, "title").isEmpty()
                    || !text(payload, "artist").isEmpty());
        return !fallbackTitle.isEmpty() || !fallbackArtist.isEmpty();
    }

    static boolean hasActivePlayer(JSONObject payload, boolean hasTrack, String album, boolean fallbackPlaying) {
        if (payload != null && payload.optBoolean("needsListener")) return false;
        boolean playing = payload == null ? fallbackPlaying : payload.optBoolean("playing");
        return hasTrack || playing || !album.isEmpty();
    }

    static boolean canLaunch(JSONObject payload, boolean active, String packageName) {
        return active && !packageName.isEmpty() && payload != null && payload.optBoolean("canLaunch");
    }

    static String time(long millis) {
        long seconds = Math.max(0, millis / 1000);
        long remainder = seconds % 60;
        return seconds / 60 + ":" + (remainder < 10 ? "0" : "") + remainder;
    }
}
