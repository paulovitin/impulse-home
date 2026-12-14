package com.havalh6.viewer;

final class NativeSceneResolution {
    private static final long REDUCE_AFTER_NANOS = 90_000_000L;
    private static final long SCALE_INTERVAL_NANOS = 2_000_000_000L;
    private static final long SLOW_DRIVING_NANOS = 1_000_000_000L / 14;
    private static final int WINDOW = 8;
    private final long[] cadence = new long[WINDOW];
    private String mode = "lev1";
    private int samples;
    private int nextSample;
    private long lastFrame;
    private long reduceSince;
    private long lastAdjustment;
    private boolean reduced;
    private boolean drivingLatched;
    private float motionScale = 0.85f;

    void setMode(String mode) {
        if (mode == null || mode.equals(this.mode)) return;
        this.mode = mode;
        motionScale = 0.85f;
        pause();
    }

    void pause() {
        lastFrame = reduceSince = lastAdjustment = 0;
        samples = nextSample = 0;
        reduced = drivingLatched = false;
    }

    float scaleFor(long now, boolean moving, boolean cameraMoving, boolean driving) {
        if (!moving) {
            pause();
            return 1f;
        }
        boolean allowReduction;
        switch (mode) {
            case "quality": case "off": case "max": return 1f;
            case "performance": return 0.6f;
            case "on": allowReduction = true; break;
            case "lev2": allowReduction = cameraMoving || driving; break;
            default:
                if (!driving) drivingLatched = false;
                allowReduction = cameraMoving || driving && (drivingLatched || drivingIsSlow());
        }
        if (!allowReduction) {
            reduceSince = 0;
            reduced = false;
            return 1f;
        }
        if (reduceSince == 0) reduceSince = now;
        if (!reduced && now - reduceSince >= REDUCE_AFTER_NANOS) {
            reduced = true;
            lastAdjustment = now;
            samples = nextSample = 0;
        }
        if (!reduced) return 1f;
        if (driving && "lev1".equals(mode)) drivingLatched = true;
        return "on".equals(mode) ? Math.min(0.75f, motionScale) : motionScale;
    }

    void framePresented(long now) {
        long interval = now - lastFrame;
        if (lastFrame != 0 && interval > 0 && interval < 500_000_000L) {
            cadence[nextSample] = interval;
            nextSample = (nextSample + 1) % WINDOW;
            samples = Math.min(samples + 1, WINDOW);
        } else samples = nextSample = 0;
        lastFrame = now;
        if (!reduced || samples < WINDOW || now - lastAdjustment < SCALE_INTERVAL_NANOS) return;
        if (countSlowerThan(50_000_000L) > WINDOW / 2) {
            motionScale = Math.max(0.65f, motionScale - 0.10f);
        } else if (countSlowerThan(25_000_000L) == 0) {
            motionScale = Math.min(0.90f, motionScale + 0.05f);
        } else return;
        lastAdjustment = now;
        samples = nextSample = 0;
    }

    private boolean drivingIsSlow() {
        return samples >= 4 && countSlowerThan(SLOW_DRIVING_NANOS) > samples / 2;
    }

    private int countSlowerThan(long nanos) {
        int count = 0;
        for (int i = 0; i < samples; i++) if (cadence[i] > nanos) count++;
        return count;
    }
}
