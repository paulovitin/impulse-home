package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class NativeSceneResolutionTest {
    private static final long TIME = 3_000_000_000L;

    @Test public void shortMotionStaysSharpAndSustainedOrbitReduces() {
        NativeSceneResolution scale = new NativeSceneResolution();
        assertEquals(1, scale.scaleFor(TIME, true, true, false), 0);
        assertEquals(1, scale.scaleFor(TIME + 89_000_000L, true, true, false), 0);
        assertEquals(0.85f, scale.scaleFor(TIME + 90_000_000L, true, true, false), 0);
        assertEquals(1, scale.scaleFor(TIME + 100_000_000L, false, false, false), 0);
    }

    @Test public void lev1UsesSustainedSlowPresentationAndRemainsReducedUntilStopping() {
        NativeSceneResolution scale = new NativeSceneResolution();
        long time = TIME;
        scale.framePresented(time);
        for (int i = 0; i < 8; i++) {
            time += i == 4 ? 110_000_000L : 16_000_000L;
            scale.framePresented(time);
            assertEquals(1f, scale.scaleFor(time, true, false, true), 0);
        }
        for (int i = 0; i < 8; i++) {
            time += 80_000_000L;
            scale.framePresented(time);
            scale.scaleFor(time, true, false, true);
        }
        assertEquals(0.85f, scale.scaleFor(time, true, false, true), 0);
        for (int i = 0; i < 8; i++) {
            time += 16_000_000L;
            scale.framePresented(time);
        }
        assertEquals(0.85f, scale.scaleFor(time, true, false, true), 0);
        assertEquals(1f, scale.scaleFor(time, false, false, false), 0);
    }

    @Test public void offAndMaxAlwaysUseNativeResolution() {
        NativeSceneResolution scale = new NativeSceneResolution();
        for (String mode : new String[] {"off", "max"}) {
            scale.setMode(mode);
            assertEquals(1, scale.scaleFor(TIME, true, true, true), 0);
            assertEquals(1, scale.scaleFor(TIME + 1_000_000_000L, true, true, true), 0);
        }
        scale.setMode("lev2");
        assertEquals(1, scale.scaleFor(TIME, true, false, true), 0);
        assertEquals(0.85f, scale.scaleFor(TIME + 90_000_000L, true, false, true), 0);
    }
}
