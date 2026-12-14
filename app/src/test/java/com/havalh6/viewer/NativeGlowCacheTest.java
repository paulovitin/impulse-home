package com.havalh6.viewer;

import org.junit.Test;

import static com.havalh6.viewer.NativeSceneState.HIGH;
import static com.havalh6.viewer.NativeSceneState.LOW;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NativeGlowCacheTest {
    private final NativeGlowCache cache = new NativeGlowCache();
    private final float[] pose = new float[NativeSceneCameraPose.FRAME_VALUES];
    private final float[] openings = new float[NativeSceneState.MIRRORS + 1];

    @Test public void lampReachUsesLayoutPixelsWhileTheRenderBufferGetsSmaller() {
        int layoutWidth = 1920;
        int taps = 28;
        float step = NativeSceneGlow.streakStepU(layoutWidth);
        for (float scale : new float[] {1f, .85f, .60f}) {
            int renderWidth = Math.round(layoutWidth * scale);
            int targetWidth = Math.round(renderWidth * .70f);
            // Convert the last tap's offset to target texels, then back to display pixels.
            float tappedTexels = taps * step * targetWidth;
            assertEquals(224f, tappedTexels * layoutWidth / targetWidth, 1e-4f);
        }
        assertEquals(224f, taps * NativeSceneGlow.streakStepU(1280) * 1280, 1e-4f);
        assertTrue(taps * NativeSceneGlow.streakStepU(1152) * layoutWidth > 373f);
    }

    @Test public void chargeChangeSurvivesSkippedFramesEvenAtAFixedCamera() {
        int pack = NativeSceneGlow.BATTERY;
        assertTrue(cache.rebuild(pack, pose, openings, 0, true));
        cache.emissionChanged();
        assertFalse(cache.rebuild(pack, pose, openings, 0, true));
        assertFalse(cache.rebuild(pack, pose, openings, 0, true));
        assertTrue(cache.rebuild(pack, pose, openings, 0, true));
        assertFalse(cache.rebuild(pack, pose, openings, 0, false));
        cache.emissionChanged();
        assertTrue(cache.rebuild(pack, pose, openings, 0, false));
    }

    @Test public void firstFrameAndExplicitInvalidationRebuildTheSamePose() {
        assertTrue(cache.rebuild(LOW, pose, openings, 0, false));
        assertFalse(cache.rebuild(LOW, pose, openings, 0, false));
        cache.reset();
        assertTrue(cache.rebuild(LOW, pose, openings, 0, false));
        assertFalse(cache.rebuild(LOW, pose, openings, 0, true));
    }

    @Test public void lampAndRideChangesBypassMotionCadence() {
        assertTrue(cache.rebuild(LOW, pose, openings, 0, false));
        pose[0] = 10;
        assertFalse(cache.rebuild(LOW, pose, openings, 0, true));
        assertTrue(cache.rebuild(LOW | HIGH, pose, openings, 0, true));
        assertFalse(cache.rebuild(LOW | HIGH, pose, openings, 0, true));
        assertTrue(cache.rebuild(LOW | HIGH, pose, openings, 25, true));
        assertFalse(cache.rebuild(LOW | HIGH, pose, openings, 25, false));
    }

    @Test public void changedMovingFramesRebuildOnTheThirdTick() {
        assertTrue(cache.rebuild(LOW, pose, openings, 0, false));
        for (int frame = 1; frame <= 6; frame++) {
            pose[5] = 20 + frame;
            openings[NativeSceneState.MIRRORS] = frame * .1f;
            if (frame % 3 == 0) assertTrue(cache.rebuild(LOW, pose, openings, 0, true));
            else assertFalse(cache.rebuild(LOW, pose, openings, 0, true));
        }
    }

    @Test public void settledGeometryFlushesPendingChangesWithoutWaitingForAnotherTick() {
        assertTrue(cache.rebuild(LOW, pose, openings, 0, false));
        openings[NativeSceneState.MIRRORS] = .5f;
        assertFalse(cache.rebuild(LOW, pose, openings, 0, true));
        assertTrue(cache.rebuild(LOW, pose, openings, 0, false));
        assertFalse(cache.rebuild(LOW, pose, openings, 0, false));
        pose[5] = 45;
        assertTrue(cache.rebuild(LOW, pose, openings, 0, false));
        assertFalse(cache.rebuild(LOW, pose, openings, 0, false));
    }
}
