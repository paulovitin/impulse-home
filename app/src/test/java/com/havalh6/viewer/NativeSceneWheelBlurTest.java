package com.havalh6.viewer;

import java.nio.ByteBuffer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class NativeSceneWheelBlurTest {
    private static final int SIZE = 64;
    private static final float REPEAT = (float) Math.toRadians(72);

    @Test public void preservesLugAndLipRadiiAndDoesNotFillEmptyBackground() {
        ByteBuffer source = ByteBuffer.allocate(SIZE * SIZE * 4);
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                double r = Math.hypot(x - 31.5, y - 31.5);
                if (r < 6) pixel(source, 45, 150, 242, 255);
                else if (r > 21 && r < 25) pixel(source, 229, 51, 26, 255);
                else pixel(source, 0, 0, 0, 0);
            }
        }
        source.flip();
        NativeSceneWheelBlurFilter.Capture capture = NativeSceneWheelBlurFilter.prepare(source, null, SIZE, REPEAT);
        assertNotNull(capture);
        ByteBuffer blurred = capture.baked;
        assertEquals(242, channel(blurred, 32, 32, 2));
        assertEquals(229, channel(blurred, 32, 55, 0));
        assertEquals(0, channel(blurred, 32, 45, 3));
        assertEquals(0, channel(blurred, 32, 63, 3));
    }

    @Test public void spreadsTintedSpokesAroundTheirOriginalRadius() {
        ByteBuffer source = ByteBuffer.allocate(SIZE * SIZE * 4);
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                double r = Math.hypot(x - 31.5, y - 31.5);
                boolean spoke = x >= 29 && x <= 34 && y > 8 && y < 31;
                if (spoke || r > 21 && r < 25) pixel(source, 15, 200, 75, 255);
                else pixel(source, 0, 0, 0, 0);
            }
        }
        source.flip();
        NativeSceneWheelBlurFilter.Capture capture = NativeSceneWheelBlurFilter.prepare(source, null, SIZE, REPEAT);
        assertNotNull(capture);
        ByteBuffer blurred = capture.baked;
        assertTrue(channel(blurred, 27, 14, 3) > 0);
        assertEquals(200, channel(blurred, 27, 14, 1));
        assertEquals(0, channel(blurred, 6, 6, 3));
        // GPU readback already orients both rows. Keep the asymmetric spoke at the top.
        assertEquals(255, channel(capture.sharp, 32, 14, 3));
        assertEquals(0, channel(capture.sharp, 32, 49, 3));
        assertEquals(0, channel(capture.sharp, 27, 14, 3));
    }

    @Test public void handlesOpaqueDriverBackgroundAndRejectsAnEmptyCapture() {
        ByteBuffer source = ByteBuffer.allocate(SIZE * SIZE * 4);
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                boolean rim = Math.hypot(x - 31.5, y - 31.5) < 20;
                if (rim) pixel(source, 0, 0, 0, 255);
                else pixel(source, 255, 0, 255, 255);
            }
        }
        source.flip();
        NativeSceneWheelBlurFilter.Capture capture = NativeSceneWheelBlurFilter.prepare(source, null, SIZE, REPEAT);
        assertNotNull(capture);
        ByteBuffer blurred = capture.baked;
        assertEquals(255, channel(blurred, 32, 32, 3));
        assertEquals(0, channel(blurred, 0, 0, 3));
        assertEquals(0, channel(capture.sharp, 0, 0, 3));
        assertNull(NativeSceneWheelBlurFilter.prepare(ByteBuffer.allocate(SIZE * SIZE * 4), null, SIZE, REPEAT));
    }

    @Test public void sharpCaptureStoresCoverageBeforeBilinearSampling() {
        ByteBuffer source = ByteBuffer.allocate(SIZE * SIZE * 4);
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                if (x == 18 && y == 32) pixel(source, 128, 64, 32, 128);
                else if (Math.hypot(x - 31.5, y - 31.5) < 13) pixel(source, 255, 128, 64, 255);
                else pixel(source, 0, 0, 0, 0);
            }
        }
        source.flip();
        NativeSceneWheelBlurFilter.Capture capture = NativeSceneWheelBlurFilter.prepare(source, null, SIZE, REPEAT);
        assertNotNull(capture);
        assertEquals(128, channel(capture.sharp, 18, 32, 3));
        for (int channelIndex = 0; channelIndex < 3; channelIndex++) {
            double edge = linear(channel(capture.sharp, 18, 32, channelIndex));
            double gap = linear(channel(capture.sharp, 17, 32, channelIndex));
            double opaque = linear(channel(capture.sharp, 19, 32, channelIndex));
            assertEquals(0, gap, 0);
            assertEquals(opaque * 128 / 255, edge, 0.003);
            assertEquals(opaque * 64 / 255, (gap + edge) / 2, 0.0015);
        }
    }

    @Test public void ratioRestoresTheLitTintAndCarriesBothShadowsAndHighlights() {
        ByteBuffer lit = ByteBuffer.allocate(SIZE * SIZE * 4);
        ByteBuffer neutral = ByteBuffer.allocate(SIZE * SIZE * 4);
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                if (Math.hypot(x - 31.5, y - 31.5) >= 24) {
                    pixel(lit, 0, 0, 0, 0);
                    pixel(neutral, 0, 0, 0, 0);
                } else {
                    pixel(lit, x < 32 ? 72 : 174, x < 32 ? 37 : 81, x < 32 ? 20 : 57, 255);
                    pixel(neutral, 138, 67, 42, 255);
                }
            }
        }
        lit.flip();
        neutral.flip();
        NativeSceneWheelBlurFilter.Capture layered = NativeSceneWheelBlurFilter.prepare(lit, neutral, SIZE, REPEAT);
        NativeSceneWheelBlurFilter.Capture reference = NativeSceneWheelBlurFilter.prepare(lit, null, SIZE, REPEAT);
        assertNotNull(layered.light);
        assertEquals(138, channel(layered.sharp, 15, 32, 0));
        assertEquals(138, channel(layered.sharp, 48, 32, 0));
        assertTrue(channel(layered.light, 15, 32, 0) < 64);
        assertTrue(channel(layered.light, 48, 32, 0) > 64);
        assertEquals(64, channel(layered.light, 0, 0, 0));
        for (int x : new int[]{15, 48}) {
            for (int color = 0; color < 3; color++) {
                double recomposed = linear(channel(layered.baked, x, 32, color)) * layered.baseGain
                        * channel(layered.light, x, 32, color) / 64.0;
                assertEquals(linear(channel(reference.baked, x, 32, color)), recomposed, 0.003);
            }
        }
    }

    @Test public void fallbackKeepsTheLitRimIfTheNeutralCaptureIsInvalid() {
        ByteBuffer lit = ByteBuffer.allocate(SIZE * SIZE * 4);
        ByteBuffer neutral = ByteBuffer.allocate(SIZE * SIZE * 4);
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                boolean rim = Math.hypot(x - 31.5, y - 31.5) < 20;
                boolean shifted = Math.hypot(x - 26.5, y - 31.5) < 20;
                pixel(lit, 117, 63, 31, rim ? 255 : 0);
                pixel(neutral, 201, 200, 100, shifted ? 255 : 0);
            }
        }
        lit.flip();
        neutral.flip();
        NativeSceneWheelBlurFilter.Capture capture = NativeSceneWheelBlurFilter.prepare(lit, neutral, SIZE, REPEAT);
        assertNull(capture.light);
        assertEquals(117, channel(capture.sharp, 32, 32, 0));
    }

    @Test public void brakeHideStartsOnlyWhenTheBakedBlurDominatesAndSpokesAreHidden() {
        assertTrue(NativeSceneWheelBlur.hideHub(true, 0.49f));
        assertTrue(NativeSceneWheelBlur.hideHub(true, 0f));
        assertTrue(!NativeSceneWheelBlur.hideHub(true, 0.5f));
        assertTrue(!NativeSceneWheelBlur.hideHub(true, 1f));
        assertTrue(!NativeSceneWheelBlur.hideHub(false, 0f));
    }

    @Test public void lightingCoordinatesCancelBothOutwardWheelRotations() {
        assertEquals(-1f, NativeSceneWheelBlur.lightHandedness(1f), 0);
        assertEquals(1f, NativeSceneWheelBlur.lightHandedness(-1f), 0);
    }

    private static double linear(int channel) {
        double value = channel / 255.0;
        return value <= 0.04045 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4);
    }

    private static void pixel(ByteBuffer bytes, int red, int green, int blue, int alpha) {
        bytes.put((byte) red).put((byte) green).put((byte) blue).put((byte) alpha);
    }

    private static int channel(ByteBuffer bytes, int x, int y, int channel) {
        return bytes.get((y * SIZE + x) * 4 + channel) & 255;
    }
}
