package com.havalh6.viewer;

/** Roof levels are in display percent. Venting occupies the first quarter of the travel. */
final class NativeStatusMotion {
    private final boolean glass;
    private float from, to;
    private long start;
    private int duration;
    private boolean initialized;

    NativeStatusMotion(boolean glass) { this.glass = glass; }

    void set(double level, long now, boolean animate) {
        float value = Double.isNaN(level) ? 0 : Math.min(100,Math.max(0,(float)level));
        if (initialized && animate && to == value) return;
        from = at(now);
        to = value;
        start = now;
        duration = !initialized || !animate ? 0 : Math.abs(from-to)<70 ? 340 : glass ? 720 : 560;
        initialized = true;
    }

    boolean moving(long now) { return now-start < duration; }

    float at(long now) {
        if (!moving(now)) return to;
        float progress = ease(Math.max(0, (now - start) / (float) duration));
        if (glass && duration == 720 && Math.min(from, to) < 25 && Math.max(from, to) > 25) {
            float vent = to > from ? .28f : .72f;
            if (progress <= vent) return lerp(from, 25, progress / vent);
            return lerp(25, to, (progress - vent) / (1 - vent));
        }
        return lerp(from, to, progress);
    }

    private static float lerp(float from, float to, float progress) { return from + (to - from) * progress; }

    /** CSS cubic-bezier(.22,.72,.25,1), evaluated on the time axis. */
    static float ease(float position) {
        if (position <= 0 || position >= 1) return Math.max(0, Math.min(1, position));
        float low = 0, high = 1;
        for (int i = 0; i < 12; i++) {
            float middle = (low + high) * .5f;
            if (bezier(middle, .22f, .25f) < position) low = middle;
            else high = middle;
        }
        return bezier((low + high) * .5f, .72f, 1);
    }

    private static float bezier(float t, float a, float b) {
        float u = 1 - t;
        return 3 * u * u * t * a + 3 * u * t * t * b + t * t * t;
    }

    static float slide(float level) { return Math.max(0,level-25)/75; }
    static float lift(float level) { return Math.min(1,level/25)*(1-slide(level)); }

    static int beltAlpha(long elapsed) {
        double wave = Math.cos((elapsed % 900L) * (2*Math.PI/900));
        return (int)Math.round(255 * (.64 + .36*wave));
    }
}
