package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;

public class NativeRimAccessorTest {
    @Test public void readsInterleavedPositionsAtTheirOffsetsWithoutChangingTheView() throws Exception {
        JSONObject gltf = document("[{\"byteOffset\":8,\"byteStride\":20}]");
        JSONObject position = accessor("VEC3", 5126, 3).put("bufferView", 0).put("byteOffset", 4);
        ByteBuffer bytes = little(56);
        for (int i = 0; i < 3; i++) {
            for (int axis = 0; axis < 3; axis++) bytes.putFloat(4 + i * 20 + axis * 4, i * 3 + axis + .25f);
        }
        bytes.mark();
        NativeRimScene.Mesh mesh = NativeRimAccessor.read(gltf, position, null, ignored -> bytes);
        assertArrayEquals(new float[]{.25f, 1.25f, 2.25f, 3.25f, 4.25f, 5.25f, 6.25f, 7.25f, 8.25f}, mesh.xyz, 0);
        assertNull(mesh.indices);
        assertEquals(0, bytes.position());
        assertEquals(56, bytes.limit());
        assertEquals(ByteOrder.LITTLE_ENDIAN, bytes.order());
        bytes.reset();
    }

    @Test public void decodesAllNormalizedQuantizedPositionTypesAndTheirEndPoints() throws Exception {
        assertQuantized(5120, 4, -128, -64, 127, new float[]{-1, -64f / 127, 1});
        assertQuantized(5121, 4, 0, 128, 255, new float[]{0, 128f / 255, 1});
        assertQuantized(5122, 8, -32768, -16384, 32767, new float[]{-1, -16384f / 32767, 1});
        assertQuantized(5123, 8, 0, 32768, 65535, new float[]{0, 32768f / 65535, 1});
    }

    @Test public void preservesUnnormalizedIntegersOnlyWithMeshQuantization() throws Exception {
        JSONObject gltf = document("[{}]");
        JSONObject position = accessor("VEC3", 5123, 3).put("bufferView", 0);
        ByteBuffer bytes = little(18);
        bytes.putShort(0, (short) 65535);
        assertThrows(IllegalArgumentException.class, () -> NativeRimAccessor.read(gltf, position, null, id -> bytes));
        gltf.put("extensionsUsed", new JSONArray().put("KHR_mesh_quantization"));
        assertEquals(65535, NativeRimAccessor.read(gltf, position, null, id -> bytes).xyz[0], 0);
    }

    @Test public void treatsUnsignedIndicesAsUnsignedAndRejectsOutOfRangeValues() throws Exception {
        JSONObject gltf = document("[{}]");
        JSONObject position = accessor("VEC3", 5126, 33000);
        JSONObject indices = accessor("SCALAR", 5121, 3).put("bufferView", 0);
        assertArrayEquals(new int[]{0, 200, 254}, NativeRimAccessor.read(gltf, position, indices,
                id -> ByteBuffer.wrap(new byte[]{0, (byte) 200, (byte) 254})).indices);
        indices.put("componentType", 5123).put("byteOffset", 2);
        ByteBuffer shorts = little(8);
        shorts.putShort(2, (short) 32768).putShort(4, (short) 3).putShort(6, (short) 32769);
        assertArrayEquals(new int[]{32768, 3, 32769}, NativeRimAccessor.read(gltf, position, indices, id -> shorts).indices);
        indices.put("componentType", 5125).put("byteOffset", 0);
        ByteBuffer ints = little(12);
        ints.putInt(0, 32999).putInt(4, 0).putInt(8, 128);
        assertArrayEquals(new int[]{32999, 0, 128}, NativeRimAccessor.read(gltf, position, indices, id -> ints).indices);
        ints.putInt(8, 0x80000000);
        assertThrows(IllegalArgumentException.class, () -> NativeRimAccessor.read(gltf, position, indices, id -> ints));
        indices.put("componentType", 5121);
        assertThrows(IllegalArgumentException.class, () -> NativeRimAccessor.read(gltf, position, indices,
                id -> ByteBuffer.wrap(new byte[]{0, 1, (byte) 255})));
    }

    @Test public void overlaysSparsePositionsOnZerosAndPatchesADenseIndexAccessor() throws Exception {
        JSONObject gltf = document("[{},{},{},{},{},{}]");
        JSONObject position = accessor("VEC3", 5126, 3).put("sparse", new JSONObject(
                "{\"count\":2,\"indices\":{\"bufferView\":0,\"componentType\":5123,\"byteOffset\":2},"
                        + "\"values\":{\"bufferView\":1,\"byteOffset\":4}}"));
        JSONObject indices = accessor("SCALAR", 5121, 3).put("bufferView", 2).put("sparse", new JSONObject(
                "{\"count\":1,\"indices\":{\"bufferView\":3,\"componentType\":5125},\"values\":{\"bufferView\":4,\"byteOffset\":1}}"));
        ByteBuffer destinations = little(6);
        destinations.putShort(2, (short) 0).putShort(4, (short) 2);
        ByteBuffer values = little(28);
        for (int i = 0; i < 6; i++) values.putFloat(4 + i * 4, i + .5f);
        ByteBuffer indexDestination = little(4);
        indexDestination.putInt(0, 1);
        ByteBuffer[] slices = {destinations, values, ByteBuffer.wrap(new byte[]{2, (byte) 200, 1}),
                indexDestination, ByteBuffer.wrap(new byte[]{(byte) 99, 0})};
        NativeRimScene.Mesh mesh = NativeRimAccessor.read(gltf, position, indices, id -> slices[id]);
        assertArrayEquals(new float[]{.5f, 1.5f, 2.5f, 0, 0, 0, 3.5f, 4.5f, 5.5f}, mesh.xyz, 0);
        assertArrayEquals(new int[]{2, 0, 1}, mesh.indices);
        destinations.putShort(4, (short) 0);
        assertThrows(IllegalArgumentException.class, () -> NativeRimAccessor.read(gltf, position, indices, id -> slices[id]));
        destinations.putShort(4, (short) 3);
        assertThrows(IllegalArgumentException.class, () -> NativeRimAccessor.read(gltf, position, indices, id -> slices[id]));
    }

    @Test public void rejectsTruncatedViewsMisalignmentAndInvalidStrideBeforeReading() throws Exception {
        JSONObject gltf = document("[{\"byteStride\":16}]");
        JSONObject position = accessor("VEC3", 5126, 3).put("bufferView", 0);
        assertThrows(IllegalArgumentException.class, () -> NativeRimAccessor.read(gltf, position, null, id -> little(43)));
        position.put("byteOffset", 2);
        assertThrows(IllegalArgumentException.class, () -> NativeRimAccessor.read(gltf, position, null, id -> little(80)));
        position.put("byteOffset", 0);
        gltf.getJSONArray("bufferViews").getJSONObject(0).put("byteStride", 256);
        assertThrows(IllegalArgumentException.class, () -> NativeRimAccessor.read(gltf, position, null, id -> little(800)));
        gltf.getJSONArray("bufferViews").getJSONObject(0).remove("byteStride");
        ByteBuffer nonfinite = little(36);
        nonfinite.putFloat(0, Float.POSITIVE_INFINITY);
        assertThrows(IllegalArgumentException.class, () -> NativeRimAccessor.read(gltf, position, null, id -> nonfinite));
    }

    @Test public void limitsAllocationsAndPreservesIoErrors() throws Exception {
        JSONObject gltf = document("[{}]");
        JSONObject huge = accessor("VEC3", 5126, NativeRimGeometry.MAX_VERTICES + 1).put("bufferView", 0);
        NativeRimAccessor.Views unread = id -> { throw new AssertionError("Unexpected view read"); };
        assertThrows(IllegalArgumentException.class, () -> NativeRimAccessor.read(gltf, huge, null, unread));
        JSONObject vertices = accessor("VEC3", 5126, 3).put("bufferView", 0);
        JSONObject hugeIndices = accessor("SCALAR", 5125, NativeRimGeometry.MAX_TRIANGLES * 3 + 3);
        assertThrows(IllegalArgumentException.class, () -> NativeRimAccessor.read(gltf, vertices, hugeIndices, unread));
        IOException failure = new IOException("fixture");
        assertSame(failure, assertThrows(IOException.class,
                () -> NativeRimAccessor.read(gltf, vertices, null, id -> { throw failure; })));
    }

    private static void assertQuantized(int type, int stride, int x, int y, int z, float[] expected) throws Exception {
        JSONObject gltf = document("[{\"byteStride\":" + stride + "}]")
                .put("extensionsRequired", new JSONArray().put("KHR_mesh_quantization"));
        JSONObject position = accessor("VEC3", type, 3).put("bufferView", 0).put("normalized", true);
        ByteBuffer bytes = little(3 * stride);
        for (int i = 0; i < 3; i++) {
            int base = i * stride;
            if (stride == 4) bytes.put(base, (byte) x).put(base + 1, (byte) y).put(base + 2, (byte) z);
            else bytes.putShort(base, (short) x).putShort(base + 2, (short) y).putShort(base + 4, (short) z);
        }
        float[] result = new float[9];
        for (int i = 0; i < 3; i++) System.arraycopy(expected, 0, result, i * 3, 3);
        assertArrayEquals(result, NativeRimAccessor.read(gltf, position, null, id -> bytes).xyz, .000001f);
    }

    private static JSONObject accessor(String type, int componentType, int count) throws Exception {
        return new JSONObject().put("type", type).put("componentType", componentType).put("count", count);
    }

    private static JSONObject document(String definitions) throws Exception {
        return new JSONObject().put("bufferViews", new JSONArray(definitions));
    }

    private static ByteBuffer little(int size) { return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN); }
}
