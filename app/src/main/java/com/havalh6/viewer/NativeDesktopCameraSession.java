package com.havalh6.viewer;

import java.util.HashMap;
import java.util.Map;

/** Temporary desktop views. Saved defaults remain in NativeDesktopStore. */
final class NativeDesktopCameraSession {
    private final Map<String, String> poses = new HashMap<>();
    private int generation;
    private String destination;
    private String interrupted;

    void leave(String desktop, String displayedFrame) {
        // Slide commit and desktop change both report departure. The latter
        // runs after cancellation, when the old flight no longer looks active.
        if (desktop == null || desktop.equals(interrupted)) return;
        if (desktop.equals(destination)) interrupted = desktop;
        else remember(desktop, displayedFrame);
    }

    void remember(String desktop, String displayedFrame) {
        if (desktop == null) return;
        NativeSceneCameraPose shown = NativeSceneCameraPose.decode(displayedFrame);
        if (shown == null) return;
        poses.put(desktop, new NativeSceneCameraPose(shown.azimuth, shown.elevation, shown.zoom,
                shown.panX, shown.panY).encode());
    }

    String get(String desktop) {
        return poses.get(desktop);
    }

    int begin(String desktop) {
        interrupted = null;
        destination = desktop;
        return ++generation;
    }

    boolean active(int request, String desktop) {
        return request == generation && destination != null && destination.equals(desktop);
    }

    // The desktop changes before its camera starts moving. During that hold
    // and the flight, the displayed pose still belongs to the transition.
    boolean canCapture() {
        return destination == null;
    }

    void finish() {
        destination = null;
    }
}
