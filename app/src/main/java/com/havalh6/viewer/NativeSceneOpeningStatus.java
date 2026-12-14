package com.havalh6.viewer;

import java.util.Arrays;

/** Pending body controls on the UI thread, using the same endpoint and timeout rules as the scene. */
final class NativeSceneOpeningStatus {
    private final long[] until = new long[NativeSceneState.SHADE + 1];
    private final int[] target = new int[until.length];
    private final boolean[] awaitingRoof = new boolean[until.length];
    // Code zero reports travel even when another control started it. Keep the
    // deadline after it elapses so an unchanged report cannot restart the label.
    private final long[] travelUntil = new long[4];
    private boolean validWindowVector;

    void begin(int panel, int count, int percent, float reported, long now) {
        for (int i = panel; i < panel + count; i++) {
            float distance = Float.isFinite(reported) ? Math.abs(percent - reported) / 100f : 1f;
            if (now < until[i]) distance = Math.max(distance, Math.abs(percent - target[i]) / 100f);
            if (i >= NativeSceneState.ROOF) awaitingRoof[i] = true;
            target[i] = percent;
            until[i] = now + NativeSceneState.openingCommandTimeoutMs(i, distance);
        }
    }

    // Any valid post-command sample, even the same value, ends the silent case.
    // During travel the ordinary timeout still protects the preview from intermediate echoes.
    boolean awaitingRoof(int panel) { return awaitingRoof[panel]; }

    boolean roofReport(int panel, double reported) {
        if (!awaitingRoof[panel] || !Double.isFinite(reported) || reported < 0) return false;
        awaitingRoof[panel] = false;
        return true;
    }

    int visualTarget(String key, long now) {
        if ("sunroof".equals(key) && awaitingRoof[NativeSceneState.ROOF]) return target[NativeSceneState.ROOF];
        if ("curtain".equals(key) && awaitingRoof[NativeSceneState.SHADE]) return target[NativeSceneState.SHADE];
        return target(key, now);
    }

    boolean confirmWindows(String value, long now) {
        int[] reports = NativeSceneState.slots(value, false);
        // A truncated packet hides travel but cannot start a second travel
        // interval when the same zero returns. Only a new pane state can do that.
        validWindowVector = reports != null && reports.length == 4;
        if (!validWindowVector) return false;
        boolean acknowledged = false;
        for (int i = 0; i < reports.length; i++) {
            int panel = NativeSceneState.WINDOWS + i;
            if (reports[i] != 0) travelUntil[i] = 0;
            else if (travelUntil[i] == 0) {
                travelUntil[i] = until[panel] > now ? until[panel]
                        : now + NativeSceneState.openingCommandTimeoutMs(panel, 1f);
            }
            if (until[panel] > now && reports[i] == (target[panel] > 50 ? 2 : 1)) {
                until[panel] = 0;
                acknowledged = true;
            }
        }
        return acknowledged;
    }

    boolean reportsTravel(int corner, long now) {
        if (!validWindowVector) return false;
        if (corner >= 0) return travelUntil[corner] > now;
        for (long deadline : travelUntil) if (deadline > now) return true;
        return false;
    }

    boolean moving(String key, long now) {
        if ("windows".equals(key)) {
            for (int i = NativeSceneState.WINDOWS; i < NativeSceneState.ROOF; i++) if (until[i] > now) return true;
            return false;
        }
        return target(key, now) >= 0;
    }

    int target(String key, long now) {
        int panel;
        switch (key) {
            case "trunk": panel = NativeSceneState.TRUNK; break;
            case "fl": panel = NativeSceneState.WINDOWS; break;
            case "fr": panel = NativeSceneState.WINDOWS + 1; break;
            case "rl": panel = NativeSceneState.WINDOWS + 2; break;
            case "rr": panel = NativeSceneState.WINDOWS + 3; break;
            case "sunroof": panel = NativeSceneState.ROOF; break;
            case "curtain": panel = NativeSceneState.SHADE; break;
            default: return -1;
        }
        return until[panel] > now ? target[panel] : -1;
    }

    long expire(long now) {
        long earliest = Long.MAX_VALUE;
        for (long deadline : travelUntil) if (deadline > now) earliest = Math.min(earliest, deadline);
        for (int i = NativeSceneState.TRUNK; i <= NativeSceneState.SHADE; i++) {
            if (until[i] <= now) until[i] = 0;
            else earliest = Math.min(earliest, until[i]);
        }
        return earliest;
    }

    void clear() {
        Arrays.fill(until, 0);
        Arrays.fill(awaitingRoof, false);
        validWindowVector = false;
        Arrays.fill(travelUntil, 0);
    }
}
