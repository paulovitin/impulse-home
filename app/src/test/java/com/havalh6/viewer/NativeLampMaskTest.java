package com.havalh6.viewer;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static com.havalh6.viewer.NativeSceneState.FOG_FRONT;
import static com.havalh6.viewer.NativeSceneState.HIGH;
import static com.havalh6.viewer.NativeSceneState.LEFT;
import static com.havalh6.viewer.NativeSceneState.LOW;
import static com.havalh6.viewer.NativeSceneState.POSITION;
import static com.havalh6.viewer.NativeSceneState.REVERSE;
import static com.havalh6.viewer.NativeSceneState.RIGHT;
import static org.junit.Assert.assertEquals;

public class NativeLampMaskTest {
    @Test public void haloSeparatesRunningLightsFromBothPhasesOfEachIndicator() {
        int on = NativeLampMask.sources(LEFT | POSITION,LEFT);
        int off = NativeLampMask.sources(POSITION,LEFT);
        assertEquals(.5f,NativeLampMask.runningLevel(on,LEFT),0);
        assertEquals(0f,NativeLampMask.runningLevel(off,LEFT),0);
        assertEquals(.75f,NativeLampMask.runningLevel(on,RIGHT),0);
        assertEquals(.75f,NativeLampMask.runningLevel(off,RIGHT),0);
        int hazard = NativeLampMask.sources(LEFT | RIGHT,LEFT | RIGHT);
        assertEquals(.5f,NativeLampMask.runningLevel(hazard,RIGHT),0);
        assertEquals(.5f,NativeLampMask.runningLevel(hazard,LEFT),0);
        assertEquals(0,NativeLampMask.sources(NativeSceneState.HAZARD,LEFT | RIGHT));
        assertEquals(0,NativeLampMask.sources(NativeSceneState.READY,0));
        assertEquals(0,(on | off | hazard) & NativeLampMask.LIGHT_FLAGS);
    }

    @Test public void rearRedHalosNeverEnableDirectionalStreaks() {
        int red = NativeSceneState.BRAKE | NativeSceneState.POSITION_REAR | NativeSceneState.FOG_REAR;
        assertEquals(red, NativeLampMask.sources(red,0));
        assertEquals(0, NativeLampMask.sources(red,0) & NativeLampMask.LIGHT_FLAGS);
        assertEquals(REVERSE, NativeLampMask.sources(red | REVERSE,0) & NativeLampMask.LIGHT_FLAGS);
        assertEquals(NativeSceneState.BRAKE, lamp("brakelight","",0,1,false).maskGroup());
        assertEquals(NativeSceneState.POSITION_REAR, lamp("positionlight_rear","",0,1,true).maskGroup());
        assertEquals(NativeSceneState.FOG_REAR, lamp("reflecting red","",0,1,true).maskGroup());
    }

    @Test public void sharedHevAndPhevBodyUsesTheInboardProjectorsForHighBeam() {
        NativeSceneLamp outer = lamp("headlightmain", "", -.86f, .86f, false);
        NativeSceneLamp fog = lamp("headlightmain", "buildingmesh-00026", -.83f, .83f, false);
        NativeSceneLamp inner = lamp("headlightmain", "", -.70f, .70f, false);
        NativeSceneLamp.splitHeadlights(Arrays.asList(outer, fog, inner));
        assertEquals(LOW, outer.maskGroup());
        assertEquals(HIGH, inner.maskGroup());
        assertEquals(FOG_FRONT, fog.maskGroup());
    }

    @Test public void explicitlyNamedGtProjectorsKeepTheirGroups() {
        NativeSceneLamp low = lamp("headlightmain", "", -.70f, .70f, true);
        NativeSceneLamp high = lamp("headlight high beam", "", -.81f, .81f, true);
        NativeSceneLamp.splitHeadlights(Arrays.asList(low, high));
        assertEquals(LOW, low.maskGroup());
        assertEquals(HIGH, high.maskGroup());
    }

    @Test public void unsplitProjectorStillProvidesBothBeams() {
        NativeSceneLamp unsplit = lamp("headlightmain", "", -.70f, .70f, false);
        NativeSceneLamp.splitHeadlights(Collections.singletonList(unsplit));
        assertEquals(LOW | HIGH, unsplit.maskGroup());
    }

    @Test public void fogAndReverseAreTheOtherStreakSourcesAndLensCoversNeverEmit() {
        assertEquals(LOW | HIGH | REVERSE | FOG_FRONT, NativeLampMask.LIGHT_FLAGS);
        for (boolean gt : new boolean[]{false, true}) {
            assertEquals(REVERSE, maskGroup("reverselight", gt));
            assertEquals(FOG_FRONT, maskGroup("fog front", gt));
            for (String label : new String[]{"body", "glass (headlight)", "glass (rear lights)",
                    "brakelight", "positionlight_front", "positionlight_rear", "light turn l", "reflecting red", ""}) {
                assertEquals(label, 0, maskGroup(label, gt));
            }
        }
    }

    private static int maskGroup(String label, boolean gt) {
        NativeSceneLamp lamp = lamp(label, "", -.8f, .8f, gt);
        return lamp == null ? 0 : lamp.maskGroup() & NativeLampMask.LIGHT_FLAGS;
    }

    private static NativeSceneLamp lamp(String label, String node, float minZ, float maxZ, boolean gt) {
        return NativeSceneLamp.bind(null, label, node, minZ, maxZ, gt, Collections.emptyMap());
    }

    @Test public void singleTurnWithPositionOffDoesNotLightTheOppositeHalo() {
        for (int side : new int[]{LEFT, RIGHT}) {
            int other = side == LEFT ? RIGHT : LEFT;
            NativeSceneState state = new NativeSceneState();
            long start = 1_000_000_000L;
            state.setLight(side, true, start);
            for (int phase : new int[]{0, 1, 2, 17, 18}) {
                long now = start + phase * NativeSceneState.BLINK_NANOS;
                int mask = NativeLampMask.sources(state.visibleLights(now), state.blinkingSides());
                assertEquals(0f, NativeLampMask.runningLevel(mask, other), 0f);
                if (phase % 2 == 0) {
                    assertEquals(POSITION, mask & POSITION);
                    assertEquals(.5f, NativeLampMask.runningLevel(mask, side), 0f);
                } else {
                    assertEquals(0, mask);
                }
            }
            state.setLight(POSITION, true, start + 19 * NativeSceneState.BLINK_NANOS);
            int visible = state.visibleLights(start + 20 * NativeSceneState.BLINK_NANOS);
            int mask = NativeLampMask.sources(visible, state.blinkingSides());
            assertEquals(.75f, NativeLampMask.runningLevel(mask, other), 0f);
            assertEquals(.5f, NativeLampMask.runningLevel(mask, side), 0f);
        }
    }
}
