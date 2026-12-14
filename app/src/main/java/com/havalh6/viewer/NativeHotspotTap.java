package com.havalh6.viewer;

final class NativeHotspotTap {
    private NativeHotspotTap() {}

    // Same inclusive limits as _onHsPointerUp on the web canvas.
    static boolean accepts(long durationMs, float dx, float dy, float density) {
        return acceptsRelease(false, false, durationMs, dx, dy, density);
    }

    // The Web X-ray button receives its own click. A moving projection must not
    // turn a canvas press into that click, or a button press into a canvas tap.
    static boolean acceptsRelease(boolean engineDown, boolean engineUp, long durationMs,
                                  float dx, float dy, float density) {
        return engineDown == engineUp && durationMs >= 0 && (engineDown || durationMs <= 280)
                && Math.hypot(dx, dy) <= 10f * density;
    }

    // _hitHotspotDot includes the outer edge and gives equal distances to
    // the later dot in drawing order. The engine shortcut is a separate button.
    static boolean matches(double distance, double nearest, boolean engine, float engineRadius) {
        return engine ? distance < nearest && distance <= engineRadius : distance <= nearest;
    }
}
