package com.havalh6.viewer;

import org.json.JSONArray;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class NativeScenePowerPathTest {
    @Test public void arrowFollowsTheCentripetalCurveByArcLength() throws Exception {
        JSONArray cable = new JSONArray("[[0,0,0],[0,0,1],[3,0,1]]");
        NativeScenePowerPath path = NativeScenePowerPath.parse(cable);
        float[] point = new float[4];

        path.locate(0.125f, point);
        // Reference samples from the vendored Three.js r137 CatmullRomCurve3.getPointAt.
        assertEquals(-.072637f, point[0], .0002f);
        assertEquals(.503026f, point[2], .0002f);
        assertEquals(-9.274f, point[3], 1f);

        path.locate(0.5f, point);
        assertEquals(.971004f, point[0], .0002f);
        assertEquals(1.156138f, point[2], .0002f);
        assertEquals(92.722f, point[3], 1f);

        path.locate(1, point);
        assertEquals(3, point[0], 0.0001f);
        assertEquals(1, point[2], 0.0001f);
    }

    @Test public void aVerticalCableSectionKeepsAUnitTangentWithRepeatedKnots() throws Exception {
        NativeScenePowerPath path = NativeScenePowerPath.parse(new JSONArray("[[0,0,0],[0,0,0],[0,2,0]]"));
        float[] point = new float[4];
        float[] tangent = new float[3];
        path.locate(.25f, point, tangent);
        assertEquals(.5f, point[1], 1e-6f);
        assertEquals(0f, tangent[0], 1e-6f);
        assertEquals(1f, tangent[1], 1e-6f);
        assertEquals(0f, tangent[2], 1e-6f);
    }

    @Test public void batterySegmentsUseTheActualPackSizeAndPreservePartialCharge() {
        assertEquals(1, NativeScenePowerPath.moduleFill(64, 6, 2), 0.0001f);
        assertEquals(0.84f, NativeScenePowerPath.moduleFill(64, 6, 3), 0.0001f);
        assertEquals(0, NativeScenePowerPath.moduleFill(64, 6, 4), 0.0001f);
        assertEquals(0.92f, NativeScenePowerPath.moduleFill(64, 3, 1), 0.0001f);
        assertEquals(0, NativeScenePowerPath.moduleFill(Float.NaN, 3, 0), 0.0001f);
    }

    @Test public void malformedOrZeroLengthCablesDoNotSpawnArrows() throws Exception {
        assertNull(NativeScenePowerPath.parse(new JSONArray("[[0,0,0],[0,0]]")));
        assertNull(NativeScenePowerPath.parse(new JSONArray("[[0,0,0],[0,0,0]]")));
    }
}
