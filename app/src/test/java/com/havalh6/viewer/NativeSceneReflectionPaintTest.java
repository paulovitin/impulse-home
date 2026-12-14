package com.havalh6.viewer;

import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NativeSceneReflectionPaintTest {
    @Test public void paintFlowUsesTheOriginalSpeedAndKeepsThePhaseWhenStopped() {
        float moving = NativeSceneReflectionPaint.advance(0f, 40f, 0.1f);
        assertEquals(0.03f, moving, 0.0001f);
        assertEquals(moving, NativeSceneReflectionPaint.advance(moving, 0f, 0.1f), 0f);
        assertEquals(0.02f, NativeSceneReflectionPaint.advance(1.99f, 40f, 0.1f), 0.0001f);
        assertEquals(0f, NativeSceneReflectionPaint.advance(moving, -40f, 1f), 0.0001f);
    }

    @Test public void acceptsScalarClearcoatAndSpecularButLeavesMappedAndTransparentMaterialsUntouched() throws Exception {
        JSONObject paint = new JSONObject("{\"pbrMetallicRoughness\":{},\"extensions\":{"
                + "\"KHR_materials_clearcoat\":{\"clearcoatFactor\":0.8},"
                + "\"KHR_materials_ior\":{\"ior\":1.45},"
                + "\"KHR_materials_specular\":{\"specularColorFactor\":[2,2,2]}}}");
        assertTrue(NativeSceneReflectionPaint.supported(paint));
        paint.getJSONObject("pbrMetallicRoughness").put("baseColorTexture", new JSONObject());
        assertFalse(NativeSceneReflectionPaint.supported(paint));
        paint.getJSONObject("pbrMetallicRoughness").remove("baseColorTexture");
        paint.put("alphaMode", "BLEND");
        assertFalse(NativeSceneReflectionPaint.supported(paint));
        assertFalse(NativeSceneReflectionPaint.isPaint("wheel"));
        assertTrue(NativeSceneReflectionPaint.isPaint("body.002"));
    }
}
