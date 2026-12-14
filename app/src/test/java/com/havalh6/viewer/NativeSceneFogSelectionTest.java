package com.havalh6.viewer;

import org.junit.Test;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;

import static com.havalh6.viewer.NativeSceneFogSelection.FRONT;
import static com.havalh6.viewer.NativeSceneFogSelection.REAR;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

public class NativeSceneFogSelectionTest {
    private static final String ID = "BuildingMesh-00027|Glass (Rear Lights)";
    private static final float[] VERTICES = {
            0, 0, 0, 0, 0,  1, 0, 0, 0, 0,  0, 1, 0, 0, 0,  1, 1, 0, 0, 0,
            5, 0, 0, 0, 0,  6, 0, 0, 0, 0,  5, 1, 0, 0, 0
    };
    private static final int[] INDICES = {0, 1, 2,  4, 5, 6,  1, 3, 2};

    @Test public void connectedFacesMatchLegacySeedAndLeaveOtherLensIslandsIntact() {
        NativeSceneFogSelection.Surface glass = fixture();
        assertArrayEquals(new int[]{0, 1, 2, 1, 3, 2}, glass.componentIndices(0));
        assertArrayEquals(new int[]{4, 5, 6}, glass.componentIndices(1));
        assertArrayEquals(glass.componentIndices(0), glass.componentIndices(2));
        assertArrayEquals(new int[0], glass.componentIndices(3));
        assertEquals(-1, NativeSceneFogSelection.seed(glass, ID));
        assertEquals(1, NativeSceneFogSelection.seed(glass, ID + "|f1"));
        assertEquals(0, NativeSceneFogSelection.seed(glass, ID + "|cx0.54"));
        assertEquals(-2, NativeSceneFogSelection.seed(glass, ID + "|f3"));
        assertEquals(-2, NativeSceneFogSelection.seed(glass, "GT|Reflecting Red|f0"));
    }

    @Test public void pickUsesWorldTransformAndRejectsHitsOutsideTheGivenDistance() {
        NativeSceneFogSelection.Surface glass = fixture();
        float[] transform = {2, 0, 0, 0,  0, 1, 0, 0,  0, 0, 1, 0,  3, 0, 2, 1};
        float[] score = {.04f};
        assertEquals(1, glass.nearestFace(transform, new float[]{13.3f, .15f, 2.05f}, score));
        assertEquals(.0025f, score[0], .00001f);
        assertEquals(-1, glass.nearestFace(transform, new float[]{0, 0, 0}, new float[]{.04f}));
    }

    @Test public void rayChoosesTheNearestIslandRegardlessOfReportedDepth() {
        NativeSceneFogSelection.Surface glass = fixture();
        float[] world = {1, 0, 0, 0,  0, 1, 0, 0,  0, 0, 1, 0,  0, 0, 1, 1};
        float[] ray = {5.2f, .2f, 10, 5.2f, .2f, -70f};
        float[] score = {Float.POSITIVE_INFINITY};
        assertEquals(1, glass.rayFace(world, ray, score));
        assertEquals(9f / 80f, score[0], .00001f);

        world[14] = -2;
        assertEquals(-1, glass.rayFace(world, ray, score));
        world[14] = 4;
        assertEquals(1, glass.rayFace(world, ray, score));
        assertEquals(6f / 80f, score[0], .00001f);
    }

    @Test public void rayMissesABoxHitOutsideTheTriangleAndRejectsIntersectionsPastItsEnd() {
        NativeSceneFogSelection.Surface glass = fixture();
        float[] world = {1, 0, 0, 0,  0, 1, 0, 0,  0, 0, 1, 0,  0, 0, 0, 1};
        assertEquals(-1, glass.rayFace(world, new float[]{5.8f, .8f, 3, 5.8f, .8f, -3},
                new float[]{Float.POSITIVE_INFINITY}));
        assertEquals(-1, glass.rayFace(world, new float[]{5.2f, .2f, 3, 5.2f, .2f, 2},
                new float[]{Float.POSITIVE_INFINITY}));
        assertEquals(1, glass.rayFace(world, new float[]{5.5f, .5f, -3, 5.5f, .5f, 3},
                new float[]{Float.POSITIVE_INFINITY}));
    }

    @Test public void writingOneGlobalGroupPreservesTheOtherFormatAndUnknownFields() throws Exception {
        String previous = "{\"fogFront\":[\"GT|Fog Front\"],\"extension\":17}";
        String next = NativeSceneFogSelection.replace(previous, REAR, Collections.singletonList(ID + "|f144"));
        assertEquals(Collections.singletonList("GT|Fog Front"), NativeSceneFogSelection.ids(next, FRONT));
        assertEquals(Collections.singletonList(ID + "|f144"), NativeSceneFogSelection.ids(next, REAR));
        assertEquals(17, new JSONObject(next).optInt("extension"));
        assertEquals(Arrays.asList("a", "b"), NativeSceneFogSelection.ids("{\"fogFront\":[\"a\",\"b\",\"a\"]}", FRONT));
        assertEquals(Collections.emptyList(), NativeSceneFogSelection.ids("bad data", FRONT));
    }

    @Test public void readsGeneratedGeometryInTheOriginalFaceOrder() throws Exception {
        NativeSceneFogSelection.Surface glass = NativeSceneFogSelection.read(
                new ByteArrayInputStream(binary(6))).get(0);
        assertEquals(ID, glass.id);
        assertEquals("BuildingMesh-00027", glass.entity);
        assertEquals(REAR, glass.group);
        assertArrayEquals(VERTICES, glass.vertices, 0);
        assertArrayEquals(INDICES, glass.indices);
    }

    @Test(expected = IOException.class) public void rejectsGeometryThatReferencesMissingVertices() throws Exception {
        NativeSceneFogSelection.read(new ByteArrayInputStream(binary(7)));
    }

    private static NativeSceneFogSelection.Surface fixture() {
        return new NativeSceneFogSelection.Surface(ID, "BuildingMesh-00027", 0, REAR, VERTICES, INDICES);
    }

    private static byte[] binary(int lastOfSecondFace) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        DataOutputStream output = new DataOutputStream(buffer);
        output.writeInt(0x49464f47);
        output.writeInt(1);
        output.writeInt(1);
        writeString(output, ID);
        writeString(output, "BuildingMesh-00027");
        output.writeInt(0);
        output.writeInt(2);
        output.writeInt(VERTICES.length / NativeSceneFogSelection.STRIDE);
        for (float vertex : VERTICES) output.writeFloat(vertex);
        output.writeInt(INDICES.length);
        for (int i = 0; i < INDICES.length; i++) output.writeInt(i == 5 ? lastOfSecondFace : INDICES[i]);
        return buffer.toByteArray();
    }

    private static void writeString(DataOutputStream output, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        output.writeInt(bytes.length);
        output.write(bytes);
    }
}
