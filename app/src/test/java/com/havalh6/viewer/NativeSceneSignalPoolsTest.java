package com.havalh6.viewer;

import org.junit.Test;

import static com.havalh6.viewer.NativeSceneSignalPools.Emitter.*;
import static org.junit.Assert.*;

public class NativeSceneSignalPoolsTest {
    @Test public void highAndFogLampsCanLayerOverLowBeams() {
        int all = NativeSceneState.LOW | NativeSceneState.HIGH | NativeSceneState.FOG_FRONT;
        assertTrue(LOW_LEFT.enabled(all));
        assertTrue(LOW_RIGHT.enabled(all));
        assertTrue(HIGH_LEFT.enabled(all));
        assertTrue(HIGH_RIGHT.enabled(all));
        assertTrue(FRONT_FOG.enabled(all));
        assertFalse(REAR_FOG.enabled(all));

        int highOff = all & ~NativeSceneState.HIGH;
        assertFalse(HIGH_LEFT.enabled(highOff));
        assertFalse(HIGH_RIGHT.enabled(highOff));
        assertTrue(LOW_LEFT.enabled(highOff));
        assertTrue(FRONT_FOG.enabled(highOff));
    }

    @Test public void highBeamsReachFartherAndFogStaysNearTheBumper() {
        assertTrue(HIGH_LEFT.x - HIGH_LEFT.length / 2 < LOW_LEFT.x - LOW_LEFT.length / 2);
        assertTrue(LOW_LEFT.width > HIGH_LEFT.width);
        assertTrue(FRONT_FOG.x - FRONT_FOG.length / 2 > LOW_LEFT.x);
        assertEquals(LOW_LEFT.z, -LOW_RIGHT.z, 0f);
        assertEquals(HIGH_LEFT.z, -HIGH_RIGHT.z, 0f);
    }

    @Test public void rearFogReverseAndBrakeUseIndependentInputs() {
        int rear = NativeSceneState.BRAKE | NativeSceneState.FOG_REAR | NativeSceneState.REVERSE;
        assertTrue(BRAKE.enabled(rear));
        assertTrue(REAR_FOG.enabled(rear));
        assertTrue(REVERSE.enabled(rear));
        assertFalse(FRONT_FOG.enabled(rear));
        assertFalse(TAIL.enabled(rear));
        assertEquals(0, NativeSceneSignalPools.MASK & NativeSceneState.HAZARD);
        for (NativeSceneSignalPools.Emitter emitter : NativeSceneSignalPools.Emitter.values()) {
            assertTrue(emitter.enabled(NativeSceneSignalPools.MASK));
            assertFalse(emitter.enabled(0));
        }
    }

    @Test public void brakingReplacesOnlyTheDimRearReflection() {
        NativeSceneState state = new NativeSceneState();
        state.setLight(NativeSceneState.LOW, true, 0);
        int dim = NativeSceneSignalPools.groundLights(state.visibleLights(0));
        assertTrue(TAIL.enabled(dim));
        assertFalse(BRAKE.enabled(dim));
        state.setLight(NativeSceneState.BRAKE, true, 1);
        state.setLight(NativeSceneState.FOG_REAR, true, 1);
        state.setLight(NativeSceneState.REVERSE, true, 1);
        int car = state.visibleLights(1);
        assertTrue(TAIL.enabled(car));
        int bright = NativeSceneSignalPools.groundLights(car);
        assertFalse(TAIL.enabled(bright));
        assertTrue(BRAKE.enabled(bright));
        assertTrue(REAR_FOG.enabled(bright));
        assertTrue(REVERSE.enabled(bright));
        state.setLight(NativeSceneState.BRAKE, false, 2);
        assertTrue(TAIL.enabled(NativeSceneSignalPools.groundLights(state.visibleLights(2))));
        state.setLight(NativeSceneState.LOW, false, 3);
        assertFalse(TAIL.enabled(NativeSceneSignalPools.groundLights(state.visibleLights(3))));
    }

    @Test public void brakingChangesStrengthWithoutShiftingTheRearGradient() {
        assertEquals(BRAKE.x, TAIL.x, 0f);
        assertEquals(BRAKE.z, TAIL.z, 0f);
        assertEquals(BRAKE.length, TAIL.length, 0f);
        assertEquals(BRAKE.width, TAIL.width, 0f);
        assertEquals(BRAKE.yaw, TAIL.yaw, 0f);
        assertEquals(.04f / .055f, TAIL.opacity / BRAKE.opacity, .00001f);
    }
}
