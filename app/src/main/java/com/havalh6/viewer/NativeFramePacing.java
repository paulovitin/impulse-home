package com.havalh6.viewer;

/**
 * Detect a persistently backed-up Android window. Both the window samples and
 * the draw callback arrive on the Filament handler. One recovery opportunity
 * expires quickly and is consumed even if user input makes the frame urgent.
 */
final class NativeFramePacing {
    private static final int LATE_STREAK = 5;
    private static final int COOLDOWN = 65;
    private final long budget;
    private long previous, expires;
    private int late, cooldown;

    NativeFramePacing(long budget) {
        this.budget = budget;
    }

    void sample(long vsync, long total, long swap, int missing) {
        // A duplicate or stale sample cannot start a streak, move the clock
        // backwards or spend any of the cooldown for a previous recovery.
        if (vsync <= previous) {
            late = 0;
            expires = 0;
            return;
        }
        if (cooldown > 0) cooldown--;
        if (missing != 0 || vsync - previous > 3 * budget) {
            late = 0;
            expires = 0;
        }
        previous = vsync;
        if (total <= budget || swap <= budget / 2 || swap > total) {
            late = 0;
            expires = 0;
            return;
        }
        if (++late >= LATE_STREAK && cooldown == 0) {
            late = 0;
            cooldown = COOLDOWN;
            expires = vsync + 4 * budget;
        }
    }

    boolean take(long now) {
        long until = expires;
        expires = 0;
        return until != 0 && now >= previous && now <= until;
    }
}
