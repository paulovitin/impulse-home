package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class NativeRimImportTest {
    private static byte[] triangle() {
        ByteBuffer bytes = ByteBuffer.allocate(36).order(ByteOrder.LITTLE_ENDIAN);
        bytes.asFloatBuffer().put(new float[]{-1,-1,.1f, 1,-1,.1f, 0,1,.1f});
        return bytes.array();
    }

    private static JSONObject scene() throws Exception {
        return new JSONObject("{\"asset\":{\"version\":\"2.0\"},\"scenes\":[{\"nodes\":[0]}],"
                + "\"nodes\":[{\"mesh\":0}],\"meshes\":[{\"primitives\":[{\"attributes\":{\"POSITION\":0}}]}],"
                + "\"accessors\":[{\"bufferView\":0,\"componentType\":5126,\"count\":3,\"type\":\"VEC3\"}],"
                + "\"bufferViews\":[{\"buffer\":0,\"byteLength\":36}],\"buffers\":[{\"byteLength\":36}]}");
    }

    private static ByteBuffer binary(JSONObject descriptor) {
        byte[] json = descriptor.toString().getBytes(StandardCharsets.UTF_8);
        int length = (json.length+3)&~3;
        ByteBuffer contents = ByteBuffer.allocateDirect(28+length+36).order(ByteOrder.LITTLE_ENDIAN);
        contents.putInt(0x46546c67).putInt(2).putInt(contents.capacity()).putInt(length).putInt(0x4e4f534a);
        contents.put(json);
        while (contents.position()<20+length) contents.put((byte)' ');
        contents.putInt(36).putInt(0x004e4942).put(triangle()).flip();
        return contents;
    }

    private static ByteBuffer text(JSONObject descriptor) {
        return ByteBuffer.wrap(descriptor.toString().getBytes(StandardCharsets.UTF_8));
    }

    @Test public void bothFormsUseTheSameMeshWithoutDecodingTheEmbeddedTexture() throws Exception {
        JSONObject doc = scene();
        ByteBuffer glb = binary(doc);
        NativeRimFit.WheelProfile profile = NativeRimImport.measure(glb.asReadOnlyBuffer());
        assertNotNull(profile);
        assertEquals(0, glb.position());
        assertEquals(1 / Math.sqrt(2),profile.normalization[0],.000001);
        doc.getJSONArray("buffers").getJSONObject(0).put("uri",
                "data:application/octet-stream;base64,"+Base64.getEncoder().encodeToString(triangle()));
        String pixels = new String(new char[1<<20]).replace((char)0,'A');
        doc.put("images",new JSONArray().put(new JSONObject().put("uri","data:image/png;base64,"+pixels)));
        AtomicInteger reads = new AtomicInteger();
        ByteBuffer json = text(doc);
        NativeRimFit.WheelProfile embedded = NativeRimImport.measure(json, bytes -> {
            reads.incrementAndGet();
            return Base64.getDecoder().decode(bytes);
        });
        assertNotNull(embedded);
        assertArrayEquals(profile.normalization,embedded.normalization,0f);
        assertEquals(profile.halfSpan,embedded.halfSpan,0f);
        assertEquals(profile.centerRayZ,embedded.centerRayZ,0f);
        assertEquals(1,reads.get());
        assertEquals(0,json.position());
        assertEquals(ByteOrder.BIG_ENDIAN,json.order());
    }

    @Test public void invalidLengthsAndExternalResourcesCannotBorrowAnotherView() throws Exception {
        JSONObject doc = scene();
        ByteBuffer truncated = binary(doc);
        truncated.limit(truncated.limit()-1);
        assertNull(NativeRimImport.measure(truncated));
        assertNull(NativeRimImport.measure(binary(doc).putInt(12,Integer.MAX_VALUE)));
        assertNull(NativeRimImport.measure(binary(doc).putInt(16,0)));
        doc.getJSONArray("buffers").getJSONObject(0).put("uri","outside.bin");
        assertNull(NativeRimImport.measure(text(doc),bytes -> { throw new AssertionError(); }));
        doc = scene();
        doc.getJSONArray("bufferViews").getJSONObject(0).put("byteOffset",Integer.MAX_VALUE);
        assertNull(NativeRimImport.measure(binary(doc)));
        doc = scene();
        doc.getJSONArray("accessors").getJSONObject(0).put("count",Integer.MAX_VALUE);
        assertNull(NativeRimImport.measure(binary(doc)));
    }

    @Test public void offsetsAreRelativeToTheRemainingBytes() throws Exception {
        ByteBuffer glb = binary(scene());
        ByteBuffer combined = ByteBuffer.allocate(glb.remaining()+13);
        combined.position(13);
        combined.put(glb).position(13);
        assertNotNull(NativeRimImport.measure(combined));
        assertEquals(13,combined.position());
    }

    @Test public void invalidDataUrisCannotInjectAMeasurement() throws Exception {
        JSONObject scene = scene();
        JSONObject buffer = scene.getJSONArray("buffers").getJSONObject(0);
        for (String uri:new String[]{"data:", "data:broken", "data:;base64,AAA=", "data:;base64,????"}) {
            buffer.put("uri",uri);
            assertNull(NativeRimImport.measure(text(scene),bytes -> Base64.getDecoder().decode(bytes)));
        }
    }
}
