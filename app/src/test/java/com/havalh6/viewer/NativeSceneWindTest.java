package com.havalh6.viewer;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;

import static org.junit.Assert.*;

public class NativeSceneWindTest {
    @Test public void startsAtFortyKmhInEitherDirectionAndTravelsFasterAtHigherSpeed() {
        assertFalse(NativeSceneWind.enabled(0f));
        assertFalse(NativeSceneWind.enabled(39.99f));
        assertTrue(NativeSceneWind.enabled(40f));
        assertTrue(NativeSceneWind.enabled(-40f));
        assertEquals(.55f, NativeSceneWind.travel(40f, 0, 1f), .00001f);
        assertEquals(2 * NativeSceneWind.travel(40f, 1, .10f), NativeSceneWind.travel(-80f, 1, .10f), .00001f);
    }

    @Test public void reversalKeepsTheHeadAtItsPhysicalPointAndDoesNotWrapTheTail() {
        float distance = NativeSceneWind.travel(40, 0, .1f);
        float lead = NativeSceneWind.advance(.25f, false, distance);
        assertEquals(.305f, lead, .00001f);
        assertEquals(.25f, NativeSceneWind.advance(lead, true, distance), .00001f);
        assertTrue(NativeSceneWind.advance(.02f, true, distance) < 0);
        assertTrue(NativeSceneWind.advance(.97f, false, distance) >= 1f);
    }

    @Test public void brightnessFollowsTheBrowserGainAndRoofEndsStayOffCentre() {
        assertEquals(.82f * .35f * 1.35f, NativeSceneWind.brightness(40), .00001f);
        assertEquals(.82f * 1.35f, NativeSceneWind.brightness(52), .00001f);
        assertEquals(NativeSceneWind.brightness(52), NativeSceneWind.brightness(-72), 0f);
        for (int i = 0; i < 100; i++) {
            float end = NativeSceneWind.roofEnd(i / 100f);
            assertTrue(Math.abs(end) >= .05f && Math.abs(end) <= .2f);
            assertEquals(i < 50, end < 0);
        }
    }

    @Test public void steeringBendsTheExitAndRoofClearsBothFlanks() {
        assertEquals(NativeSceneWind.lateral(.5f, 1, .58f, .42f, 1f, 0f),
                NativeSceneWind.lateral(.5f, 1, .58f, .42f, 1f, .55f), 0f);
        assertTrue(NativeSceneWind.lateral(1f, 1, .58f, .42f, 1f, .55f)
                < NativeSceneWind.lateral(1f, 1, .58f, .42f, 1f, 0f));
        assertEquals(1f, NativeSceneWind.height(.45f, 0, 0), .0001f);
        assertTrue(NativeSceneWind.height(.45f, 0, 0) > NativeSceneWind.height(.45f, 1, 0));
        assertEquals(.5f, NativeSceneWind.height(0, 0, 0), 0f);
    }
    @Test public void roofFollowsTheHigherOfTheMeasuredMeshAndAerodynamicLead() throws IOException {
        NativeSceneWindProfile low = NativeSceneWindProfile.read(new ByteArrayInputStream(profile(1, .1f)));
        NativeSceneWindProfile high = NativeSceneWindProfile.read(new ByteArrayInputStream(profile(1, 1.85f)));
        assertEquals(1.0f, NativeSceneWind.pathHeight(.45f, 0, 0, 0, 0, 1, 4, low), .0001f);
        assertEquals(1.85f, NativeSceneWind.pathHeight(.45f, 0, 0, 0, 0, 1, 4, high), .0001f);
        assertEquals(.42f, high.heightAt(8, 0, 1, 4), .0001f);
        assertEquals(.51f, NativeSceneWind.pathHeight(.72f / 1.70f, 1, 0, 0, 0, 1, 4, null), .0001f);
    }

    @Test public void missingCorruptAndUnrecognizedProfilesAreRejected() throws IOException {
        byte[] valid = profile(1, 1f);
        assertThrows(IOException.class, () -> NativeSceneWindProfile.read(new ByteArrayInputStream(Arrays.copyOf(valid, 120))));
        assertThrows(IOException.class, () -> NativeSceneWindProfile.read(new ByteArrayInputStream(Arrays.copyOf(valid, 241))));
        assertThrows(IOException.class, () -> NativeSceneWindProfile.read(new ByteArrayInputStream(profile(2, 1f))));
        assertThrows(IOException.class, () -> NativeSceneWindProfile.read(new ByteArrayInputStream(profile(1, Float.NaN))));
    }

    @Test public void splineKeepsTheTwoEndpointsAndSamplesAStraightLineEvenly() {
        NativeSceneWindSpline curve = new NativeSceneWindSpline(48);
        for (int i = 0; i < NativeSceneWindSpline.CONTROLS; i++) curve.set(i, i, 2, 3);
        curve.sample();
        for (int i = 0; i < 48; i++) {
            assertEquals(8f * i / 47, curve.points[i * 3], .00001f);
            assertEquals(2f, curve.points[i * 3 + 1], 0f);
            assertEquals(3f, curve.points[i * 3 + 2], 0f);
        }
        for (int i = 0; i < NativeSceneWindSpline.CONTROLS; i++) curve.set(i, 4, 5, 6);
        curve.sample();
        assertEquals(5f, curve.points[70], 0f);
    }

    private static byte[] profile(int version, float height) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream data = new DataOutputStream(bytes)) {
            data.writeInt(0x4957494e);
            data.writeInt(version);
            data.writeFloat(-2f);
            data.writeFloat(2f);
            for (int i = 0; i < NativeSceneWindProfile.BINS; i++) data.writeFloat(height);
        }
        return bytes.toByteArray();
    }
}
