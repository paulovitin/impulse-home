package com.havalh6.viewer;

import java.util.Arrays;

/** Only light sources, camera and occluding geometry affect the image. */
final class NativeGlowCache {
    private final float[] recordedPose = new float[NativeSceneCameraPose.FRAME_VALUES];
    private final float[] recordedOpenings = new float[NativeSceneState.MIRRORS+1];
    private int lastLights;
    private float lastRide;
    private int skipped;
    private boolean changed;

    void reset() { lastLights = 0; changed = false; }

    void emissionChanged() { changed = true; }

    boolean rebuild(int lights,float[] pose,float[] openings,float ride,boolean moving) {
        if (lights == lastLights && lastRide == ride) {
            if (!changed && Arrays.equals(recordedPose,pose) && Arrays.equals(recordedOpenings,openings)) {
                skipped = 0;
                return false;
            }
            // Match the mobile post-processing cadence. Always finish on the exact settled pose.
            if (moving && ++skipped < 3) return false;
        }
        lastLights = lights;
        changed = false;
        lastRide = ride;
        skipped = 0;
        System.arraycopy(pose,0,recordedPose,0,pose.length);
        System.arraycopy(openings,0,recordedOpenings,0,openings.length);
        return true;
    }
}
