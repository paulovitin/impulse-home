package com.havalh6.viewer;

/** Distinguishes a gesture's visible preview from a level already sent to the vehicle. */
final class NativePanelRoofGesture {
    // Shared across panels, separately for each actuator.
    static final class Owner {
        private Runnable cancel;
        private NativePanelRoofGesture active;

        void start(Runnable next, NativePanelRoofGesture gesture) {
            replace(next);
            active = gesture;
        }

        boolean open(int requested, double reported, int closedThrough) {
            // The collective action follows the slider even before its 140 ms write.
            return (active != null ? active.preview : requested >= 0 ? requested : reported) > closedThrough;
        }

        void replace(Runnable next) {
            Runnable previous = cancel;
            cancel = next;
            active = null;
            if (previous != null) previous.run();
        }

        void release(Runnable current) {
            if (cancel != current) return;
            cancel = null;
            active = null;
        }
    }

    // Settings' toggleSunroofCurtain uses any opening; status tolerates two percent.
    static int closedThrough(String type) { return "vehicleOpenings".equals(type) ? 0 : 2; }

    static boolean groupAvailable(boolean glass, boolean shade) { return glass && shade; }

    boolean tracking;
    int preview;
    private int start;
    private int sent;
    private float origin;
    private long originUntil;

    void begin(int start) {
        tracking = true;
        this.start = start;
        preview = start;
        sent = -1;
        originUntil = 0;
    }

    // The scene starts protecting the target at preview time, before the
    // debounced write. Keep that origin until the gesture or its guard ends.
    void previewLevel(int panel, int level, float reported, long now) {
        if (now >= originUntil) origin = reported;
        float travel = Math.max(Math.abs(level - origin), Math.abs(level - preview));
        originUntil = now + NativeSceneState.openingCommandTimeoutMs(panel, travel / 100f);
        preview = level;
    }

    float travelReference(int level, float reported, long now) {
        return now < originUntil && Math.abs(level - origin) > Math.abs(level - reported) ? origin : reported;
    }

    boolean needsSend(int level) { return level != lastCommanded(); }

    void sent(int level) { sent = level; }

    int lastCommanded() { return sent >= 0 ? sent : start; }

    int settledLevel(boolean sunroof) {
        return preview == start && sent < 0 ? start : NativePanelStatus.snapLevel(sunroof, preview, true);
    }

    static double displayLevel(double reported, int requested, boolean available) {
        return available && requested >= 0 ? requested : reported;
    }
}
