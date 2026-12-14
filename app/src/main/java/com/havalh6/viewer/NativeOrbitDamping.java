package com.havalh6.viewer;

/** Retain the unconsumed part of a drag. Damping never adds distance to the gesture. */
final class NativeOrbitDamping {
    private static final float FACTOR = .08f;
    private float turn, tilt, horizontal, vertical;
    private double distanceScale = 1;
    // Bounds of the composed pinch in Web units (the body is five units long).
    private static final double MIN_DISTANCE = 2, MAX_DISTANCE = 120;
    private double lower = MIN_DISTANCE, upper = MAX_DISTANCE;
    private boolean pendingFrame;
    float yaw, pitch, panX, panY;

    void drag(float dx, float dy, boolean pan, int width, int height) {
        if (width<=0 || height<=0 || !Float.isFinite(dx) || !Float.isFinite(dy)) return;
        if (pan) {
            horizontal += dx/width;
            vertical += dy/height;
        } else {
            // OrbitControls uses one revolution per viewport height on both axes.
            turn -= dx/height*360f;
            tilt += dy/height*360f;
        }
    }

    // OrbitControls stores unconsumed motion and the target shift in world
    // units. Convert both to the new pixel scale until the frame rebases them.
    float framePanX, framePanY;

    void move(float dx, float dy, boolean pan, int width, int height, float factor,
              double radius, double length, boolean ortho) {
        if (factor == 1 || !(radius > 0 && length > 0)) {
            drag(dx, dy, pan, width, height);
            scaleDistance(factor);
            return;
        }
        double before = projectedDistance(radius, length, ortho);
        scaleDistance(factor);
        float ratio = (float) (before / projectedDistance(radius, length, ortho));
        // dollyOut changes orthographic zoom immediately. The perspective
        // radius changes only in update(), after the new pan was accumulated.
        if (!ortho) drag(dx, dy, pan, width, height);
        horizontal *= ratio;
        vertical *= ratio;
        framePanX *= ratio;
        framePanY *= ratio;
        if (ortho) drag(dx, dy, pan, width, height);
    }

    boolean active() {
        return turn!=0 || tilt!=0 || horizontal!=0 || vertical!=0;
    }

    // Camera preparation precedes beginFrame. Retry a rejected frame with
    // the same damping step, while pointer moves still advance immediately.
    private boolean tickPrepared;

    boolean prepareTick() {
        if (tickPrepared || !active()) return false;
        tickPrepared = true;
        return true;
    }

    boolean interrupted() { return pendingFrame || tickPrepared || active(); }

    void frameSubmitted() { tickPrepared = false; }

    // OrbitControls updates once per pointer move and once per animation tick.
    // A delayed tick still consumes just one step, including after an idle pause.
    void advance() {
        pendingFrame = true;
        float amount = FACTOR;
        if (Math.abs(turn)<.025f && Math.abs(tilt)<.025f &&
                Math.abs(horizontal)<.00012f && Math.abs(vertical)<.00012f) amount=1;
        yaw=turn*amount;
        pitch=tilt*amount;
        panX=horizontal*amount;
        panY=vertical*amount;
        framePanX += panX;
        framePanY += panY;
        turn-=yaw;
        tilt-=pitch;
        horizontal-=panX;
        vertical-=panY;
    }

    void scaleDistance(float factor) {
        if (!(factor > 0) || !Float.isFinite(factor) || factor == 1) return;
        distanceScale *= factor;
        // Clamp after each pointer move, including a reversal at a zoom limit
        // before the next frame. The first move can start anywhere in [2,120].
        lower = Math.max(MIN_DISTANCE, Math.min(MAX_DISTANCE, lower * factor));
        upper = Math.max(MIN_DISTANCE, Math.min(MAX_DISTANCE, upper * factor));
    }

    boolean pendingFrame() { return pendingFrame; }

    static double perspectiveDistance(double distance, double carLength) {
        double unit = carLength / 5;
        return Math.max(MIN_DISTANCE * unit, Math.min(MAX_DISTANCE * unit, distance));
    }

    double takeDistance(double distance, double carLength, boolean orthographic) {
        double next = projectedDistance(distance, carLength, orthographic);
        clearScale();
        return next;
    }

    private double projectedDistance(double distance, double carLength, boolean orthographic) {
        double unit = carLength / 5;
        double scaled = distance * distanceScale;
        // In orthographic mode a pinch changes the projection, not the orbit radius.
        return orthographic ? Math.max(.01 * carLength, Math.min(100 * carLength, scaled))
                : Math.max(lower * unit, Math.min(upper * unit, scaled));
    }

    private void clearScale() {
        framePanX = framePanY = 0;
        pendingFrame = false;
        distanceScale = 1;
        lower = MIN_DISTANCE;
        upper = MAX_DISTANCE;
    }

    void cancel() {
        tickPrepared = false;
        turn=tilt=horizontal=vertical=yaw=pitch=panX=panY=0;
        clearScale();
    }
}
