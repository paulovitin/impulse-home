package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class NativeRimFitTest {
    private static final float EPSILON = 1e-6f;
    private static final float[] IDENTITY = {
            1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1
    };

    @Test public void normalizesBeforeScalingAndKeepsBothRimsUprightAndOutward() {
        float[] normalization = {
                0, 0, -2, 0, 0, 2, 0, 0, 2, 0, 0, 0, -4, 6, 8, 1
        };
        NativeRimFit.WheelProfile wheel = new NativeRimFit.WheelProfile(normalization, .5f, 1f, .2f);
        NativeRimFit.Result fit = NativeRimFit.calculate(wheel, tire(.08f, .11f, .127f), 20, 2, null);
        assertEquals(.52f, fit.rimRadius, EPSILON);
        assertEquals(.226f, fit.rimFace, EPSILON);
        assertEquals(-.0351f, fit.autoDepthMeters, EPSILON);
        assertArrayEquals(new float[]{0, 0, .099f}, transform(fit.left, 4, -3, 2), EPSILON);
        assertArrayEquals(new float[]{0, 0, -.099f}, transform(fit.right, 4, -3, 2), EPSILON);
        assertArrayEquals(new float[]{.52f, -.52f, .226f}, transform(fit.left, 3.75f, -3.5f, 2.5f), EPSILON);
        assertArrayEquals(new float[]{-.52f, -.52f, -.226f}, transform(fit.right, 3.75f, -3.5f, 2.5f), EPSILON);
        assertTrue(determinant(fit.left) > 0);
        assertTrue(determinant(fit.right) > 0);
    }

    @Test public void clampsOutsideTheProfileAndInterpolatesEachTableIndependently() {
        NativeRimFit.TireProfile tire = new NativeRimFit.TireProfile(.08f,
                new float[]{.24f, .251f, .271f, .29f},
                new float[]{.10f, .12f, .14f, .12f},
                new float[]{.10f, .10f, .04f, .06f});
        NativeRimFit.WheelProfile wheel = new NativeRimFit.WheelProfile(IDENTITY, .5f, .5f, 0);
        NativeRimFit.Result low = NativeRimFit.calculate(wheel, tire, -Float.MAX_VALUE, 1, "custom");
        NativeRimFit.Result high = NativeRimFit.calculate(wheel, tire, Float.POSITIVE_INFINITY, 1, "custom");
        NativeRimFit.Result between = NativeRimFit.calculate(wheel, tire, 20.5f, 1, "custom");
        assertEquals(.24f, low.rimRadius, EPSILON);
        assertEquals(.103f, low.rimFace, EPSILON);
        assertEquals(.29f, high.rimRadius, EPSILON);
        assertEquals(.123f, high.rimFace, EPSILON);
        assertEquals(.261f, between.rimRadius, EPSILON);
        assertEquals(.133f, between.rimFace, EPSILON);
        assertEquals(.14f, between.left[10], EPSILON);
    }

    @Test public void catalogProudBiasMovesTheFaceAndBrakeWithoutChangingRadialOrAxialScale() {
        NativeRimFit.TireProfile tire = tire(.08f, .10f, .20f);
        NativeRimFit.WheelProfile wheel = new NativeRimFit.WheelProfile(IDENTITY, .4f, .45f, .35f);
        NativeRimFit.Result standard = NativeRimFit.calculate(wheel, tire, 22, 4, "haval_phev");
        NativeRimFit.Result gt = NativeRimFit.calculate(wheel, tire, 22, 4, "haval_gt");
        assertEquals(standard.rimRadius, gt.rimRadius, EPSILON);
        assertEquals(.254f * 4, gt.left[10], EPSILON);
        assertEquals(standard.left[10], gt.left[10], EPSILON);
        assertEquals(.005f * 4, gt.rimFace - standard.rimFace, EPSILON);
        assertEquals(.005f * 4, gt.left[14] - standard.left[14], EPSILON);
        assertEquals(-.005f * 4, gt.right[14] - standard.right[14], EPSILON);
        assertEquals(.005f, gt.autoDepthMeters - standard.autoDepthMeters, EPSILON);
    }

    @Test public void supportsADeepRimAndPreservesBaselineForAnUnmeasuredSpan() {
        NativeRimFit.WheelProfile wheel = new NativeRimFit.WheelProfile(IDENTITY, .8f, 2, -.4f);
        NativeRimFit.Result deep = NativeRimFit.calculate(wheel, tire(.085f, .095f, .001f), 21, 3, "custom");
        NativeRimFit.Result unknown = NativeRimFit.calculate(wheel, tire(.085f, .095f, 0), 21, 3, "custom");
        assertEquals(.0015f, deep.left[10], EPSILON);
        assertEquals(.294f, transform(deep.left, 0, 0, .8f)[2], EPSILON);
        assertEquals(.254f * 3, unknown.left[10], EPSILON);
        assertTrue(unknown.left[14] < 0);
        assertEquals(unknown.rimFace, transform(unknown.left, 0, 0, .8f)[2], EPSILON);
    }

    @Test public void leavesBrakesUnspecifiedWithoutGeometryAndRejectsInvalidSceneInputs() {
        NativeRimFit.WheelProfile noRay = new NativeRimFit.WheelProfile(IDENTITY, .5f, 0, Float.NaN);
        NativeRimFit.WheelProfile rim = new NativeRimFit.WheelProfile(IDENTITY, .5f, 0, 0);
        NativeRimFit.TireProfile tire = tire(.08f, .10f, .20f);
        assertTrue(Float.isNaN(NativeRimFit.calculate(noRay, tire, 21, 1, "").autoDepthMeters));
        assertTrue(Float.isNaN(NativeRimFit.calculate(rim, tire(Float.NEGATIVE_INFINITY, .10f, .20f),
                21, 1, "").autoDepthMeters));
        assertThrows(IllegalArgumentException.class, () -> NativeRimFit.calculate(rim, tire, Float.NaN, 1, ""));
        assertThrows(IllegalArgumentException.class, () -> NativeRimFit.calculate(rim, tire, 21, 0, ""));
        assertThrows(IllegalArgumentException.class, () -> new NativeRimFit.WheelProfile(new float[16], .5f, 0, 0));
    }

    private static NativeRimFit.TireProfile tire(float caliper, float face, float span) {
        return new NativeRimFit.TireProfile(caliper, new float[]{.25f, .26f, .27f, .28f},
                new float[]{face, face, face, face}, new float[]{span, span, span, span});
    }

    private static float[] transform(float[] m, float x, float y, float z) {
        return new float[]{m[0] * x + m[4] * y + m[8] * z + m[12],
                m[1] * x + m[5] * y + m[9] * z + m[13],
                m[2] * x + m[6] * y + m[10] * z + m[14]};
    }

    private static float determinant(float[] m) {
        return m[0] * (m[5] * m[10] - m[6] * m[9])
                - m[4] * (m[1] * m[10] - m[2] * m[9])
                + m[8] * (m[1] * m[6] - m[2] * m[5]);
    }
}
