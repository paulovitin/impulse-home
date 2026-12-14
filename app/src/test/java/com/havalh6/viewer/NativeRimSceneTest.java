package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class NativeRimSceneTest {
    private static final float[] WHEEL = {
            -1, -1, -.25f, 1, -1, -.25f, 1, 1, -.25f, -1, 1, -.25f,
            -1, -1, .25f, 1, -1, .25f, 1, 1, .25f, -1, 1, .25f
    };
    private static final int[] BACK_FACING = {0, 2, 1, 0, 3, 2, 4, 6, 5, 4, 7, 6};

    @Test public void selectsTheDeclaredSceneAndComposesParentMatrixWithChildTrs() throws Exception {
        JSONObject gltf = document(
                "[{\"mesh\":0},{\"children\":[2],"
                        + "\"matrix\":[0,1,0,0,-1,0,0,0,0,0,1,0,3,4,5,1],\"translation\":[99,0,0]},"
                        + "{\"mesh\":1,\"translation\":[2,0,1],\"scale\":[2,2,2],"
                        + "\"rotation\":[0,0,0.7071067811865476,0.7071067811865476]}]",
                "[{\"nodes\":[0]},{\"nodes\":[1]}]");
        gltf.put("scene", 1);
        JSONObject mesh = primitive(4).put("attributes", new JSONObject().put("POSITION", 0));
        gltf.put("accessors", new JSONArray().put(new JSONObject("{\"min\":[-1,-1,-0.25],\"max\":[1,1,0.25]}")));
        gltf.put("meshes", new JSONArray().put(shape(primitive(4))).put(shape(mesh)));

        AtomicInteger calls = new AtomicInteger();
        NativeRimFit.WheelProfile actual = NativeRimScene.measure(gltf, primitive -> {
            calls.incrementAndGet();
            assertSame(mesh, primitive);
            return new NativeRimScene.Mesh(WHEEL, BACK_FACING);
        });
        assertEquals(1, calls.get());

        float[] world = new float[WHEEL.length];
        for (int i = 0; i < WHEEL.length; i += 3) {
            world[i] = 3 - 2 * WHEEL[i];
            world[i + 1] = 6 - 2 * WHEEL[i + 1];
            world[i + 2] = 6 + 2 * WHEEL[i + 2];
        }
        JSONObject reference = document("[{\"mesh\":0}]", "[{\"nodes\":[0]}]");
        reference.put("meshes", new JSONArray().put(shape(primitive(4))));
        assertProfile(NativeRimScene.measure(reference, ignored -> new NativeRimScene.Mesh(world, BACK_FACING)), actual);
    }

    @Test public void defaultsToSceneZeroSkipsNonTrianglesAndUsesTheDefaultVariantMaterial() throws Exception {
        JSONObject gltf = document("[{\"mesh\":0}]", "[{\"nodes\":[0]}]");
        gltf.put("materials", new JSONArray("[{\"doubleSided\":false},{\"doubleSided\":true}]"));
        JSONObject triangles = primitive(4).put("material", 0).put("extensions", new JSONObject(
                "{\"KHR_materials_variants\":{\"mappings\":[{\"material\":1,\"variants\":[0]}]}}"));
        JSONObject mesh = shape(primitive(1));
        mesh.getJSONArray("primitives").put(triangles);
        gltf.put("meshes", new JSONArray().put(mesh));
        NativeRimScene.Decoder decoder = primitive -> {
            assertSame(triangles, primitive);
            return new NativeRimScene.Mesh(WHEEL, BACK_FACING);
        };
        NativeRimFit.WheelProfile defaultMaterial = NativeRimScene.measure(gltf, decoder);
        triangles.put("material", 1);
        NativeRimFit.WheelProfile twoSided = NativeRimScene.measure(gltf, decoder);
        assertTrue(defaultMaterial.centerRayZ < twoSided.centerRayZ);
    }

    @Test public void decodesARepeatedPrimitiveOnceButMeasuresBothInstances() throws Exception {
        JSONObject gltf = document("[{\"children\":[2],\"translation\":[-2,0,0]},"
                + "{\"children\":[2],\"translation\":[2,0,0]},{\"mesh\":0}]", "[{\"nodes\":[0,1]}]");
        gltf.put("meshes", new JSONArray().put(shape(primitive(4))));
        AtomicInteger calls = new AtomicInteger();
        NativeRimFit.WheelProfile instanced = NativeRimScene.measure(gltf, ignored -> {
            calls.incrementAndGet();
            return new NativeRimScene.Mesh(WHEEL, BACK_FACING);
        });
        assertEquals(1, calls.get());
        assertEquals(0, instanced.normalization[12], .001);
        assertEquals(0, instanced.normalization[13], .001);
        assertEquals(0, instanced.normalization[14], .001);
    }

    @Test public void acceptsAnUnindexedPrimitiveAndFallsBackToDecodedBounds() throws Exception {
        JSONObject gltf = document("[{\"mesh\":0}]", "[{\"nodes\":[0]}]");
        gltf.put("meshes", new JSONArray().put(shape(new JSONObject())));
        float[] vertices = new float[BACK_FACING.length * 3];
        for (int i = 0; i < BACK_FACING.length; i++) System.arraycopy(WHEEL, BACK_FACING[i] * 3, vertices, i * 3, 3);
        NativeRimFit.WheelProfile indexed = NativeRimScene.measure(gltf, ignored -> new NativeRimScene.Mesh(WHEEL, BACK_FACING));
        assertProfile(indexed, NativeRimScene.measure(gltf, ignored -> new NativeRimScene.Mesh(vertices, null)));
    }

    @Test public void normalizedPositionsUseDecodedBoundsInsteadOfQuantizedUnits() throws Exception {
        JSONObject gltf = document("[{\"mesh\":0}]", "[{\"nodes\":[0]}]");
        JSONObject primitive = primitive(4).put("attributes", new JSONObject().put("POSITION", 0));
        gltf.put("meshes", new JSONArray().put(shape(primitive)));
        JSONObject stored = new JSONObject("{\"componentType\":5120,\"normalized\":true,"
                + "\"min\":[0,-127,-32],\"max\":[127,127,32]}");
        gltf.put("accessors", new JSONArray().put(stored));
        float[] offCenter = WHEEL.clone();
        for (int i = 0; i < offCenter.length; i += 3) offCenter[i] = (offCenter[i] + 1) / 2;
        NativeRimScene.Decoder decoder = ignored -> new NativeRimScene.Mesh(offCenter, BACK_FACING);
        NativeRimFit.WheelProfile quantized = NativeRimScene.measure(gltf, decoder);
        stored.remove("min");
        stored.remove("max");
        assertProfile(NativeRimScene.measure(gltf, decoder), quantized);
    }

    @Test public void rejectsCyclesDeepTraversalAndBadReferencesBeforeDecoding() throws Exception {
        NativeRimScene.Decoder unexpected = ignored -> { throw new AssertionError("Unexpected rim decode"); };
        JSONObject cycle = document("[{\"children\":[1]},{\"children\":[0]}]", "[{\"nodes\":[0]}]");
        assertEquals("Cycle in rim hierarchy", assertThrows(IllegalArgumentException.class,
                () -> NativeRimScene.measure(cycle, unexpected)).getMessage());
        JSONObject fractional = document("[{}]", "[{\"nodes\":[0.25]}]");
        assertThrows(IllegalArgumentException.class, () -> NativeRimScene.measure(fractional, unexpected));
        JSONObject wrongScene = document("[{}]", "[{\"nodes\":[0]}]").put("scene", 1);
        assertThrows(IllegalArgumentException.class, () -> NativeRimScene.measure(wrongScene, unexpected));

        JSONArray chain = new JSONArray();
        for (int i = 0; i < 200; i++) chain.put(new JSONObject().put("children", new JSONArray().put(i + 1)));
        chain.put(new JSONObject());
        JSONObject deep = document("[]", "[{\"nodes\":[0]}]").put("nodes", chain);
        assertThrows(IllegalArgumentException.class, () -> NativeRimScene.measure(deep, unexpected));
    }

    @Test public void rejectsWideExpansionEvenWhenEachBranchIsShallowAndAcyclic() throws Exception {
        JSONArray rows = new JSONArray(), columns = new JSONArray();
        for (int i = 0; i < 300; i++) { rows.put(1); columns.put(2); }
        JSONObject gltf = document("[]", "[{\"nodes\":[0]}]").put("nodes", new JSONArray()
                .put(new JSONObject().put("children", rows))
                .put(new JSONObject().put("children", columns))
                .put(new JSONObject()));
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> NativeRimScene.measure(gltf, ignored -> { throw new AssertionError("Unexpected rim decode"); }));
        assertEquals("Rim hierarchy exceeds traversal limits", error.getMessage());
    }

    @Test public void rejectsMalformedTransformsAndBoundsBeforeDecoding() throws Exception {
        NativeRimScene.Decoder unexpected = ignored -> { throw new AssertionError("Unexpected rim decode"); };
        JSONObject nonAffine = document("[{\"matrix\":[1,0,0,1,0,1,0,0,0,0,1,0,0,0,0,1]}]", "[{\"nodes\":[0]}]");
        assertThrows(IllegalArgumentException.class, () -> NativeRimScene.measure(nonAffine, unexpected));
        JSONObject wrongTranslation = document("[{\"translation\":[1,2,\"3\"]}]", "[{\"nodes\":[0]}]");
        assertThrows(IllegalArgumentException.class, () -> NativeRimScene.measure(wrongTranslation, unexpected));
        JSONObject gltf = document("[{\"mesh\":0}]", "[{\"nodes\":[0]}]");
        JSONObject mesh = primitive(4).put("attributes", new JSONObject().put("POSITION", 0));
        gltf.put("meshes", new JSONArray().put(shape(mesh)));
        gltf.put("accessors", new JSONArray("[{\"min\":[2,0,0],\"max\":[1,1,1]}]"));
        assertThrows(IllegalArgumentException.class, () -> NativeRimScene.measure(gltf, unexpected));
    }

    @Test public void propagatesDecoderIoErrors() throws Exception {
        JSONObject gltf = document("[{\"mesh\":0}]", "[{\"nodes\":[0]}]");
        gltf.put("meshes", new JSONArray().put(shape(primitive(4))));
        IOException unreadable = new IOException("fixture");
        assertSame(unreadable, assertThrows(IOException.class,
                () -> NativeRimScene.measure(gltf, ignored -> { throw unreadable; })));
    }

    private static JSONObject document(String nodes, String scenes) throws Exception {
        return new JSONObject().put("nodes", new JSONArray(nodes)).put("scenes", new JSONArray(scenes));
    }

    private static JSONObject shape(JSONObject primitive) throws Exception {
        return new JSONObject().put("primitives", new JSONArray().put(primitive));
    }

    private static JSONObject primitive(int mode) throws Exception {
        return new JSONObject().put("mode", mode);
    }

    private static void assertProfile(NativeRimFit.WheelProfile expected, NativeRimFit.WheelProfile actual) {
        assertArrayEquals(expected.normalization, actual.normalization, .001f);
        assertEquals(expected.outerZ, actual.outerZ, .001);
        assertEquals(expected.halfSpan, actual.halfSpan, .001);
        assertEquals(expected.centerRayZ, actual.centerRayZ, .001);
    }
}
