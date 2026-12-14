package com.havalh6.viewer;

/** The most recent movement segment, sampled until release. */
final class NativeDesktopSwipeInput {
    private long previousTime;
    private float previousX;
    private float speed;

    void start(float x, long time) {
        previousX = x;
        previousTime = time;
        speed = 0f;
    }

    void move(float x, long time) {
        long delta = time - previousTime;
        if (delta <= 0) return;
        speed = (x - previousX) * 1000f / delta;
        previousX = x;
        previousTime = time;
    }

    float speed() { return speed; }

    // Web driving chips block page swipes but still inherit the card's long press.
    static boolean watchWidgetPress(String type, boolean maySwipe) {
        return maySwipe || "driving".equals(type);
    }

    static boolean cancelTap(boolean moved, boolean childOwnsGesture, boolean claimed) {
        return moved && !childOwnsGesture && !claimed;
    }
}
