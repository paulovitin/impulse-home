package com.havalh6.viewer;

import org.json.JSONObject;

final class NativeSceneWindowGlass {
    static final float DAY_IBL = 24_000f;
    static final float DIM_IBL = 8_500f;
    // Compensate for the darker diffuse response of the native glass while keeping the film opacity.
    static final float DIFFUSE_GAIN = 1.0f;
    static final float WINDSHIELD_DIFFUSE_GAIN = 2.3f;
    static final String REFLECTANCE = "reflectance";
    private static final String CLEARCOAT = "KHR_materials_clearcoat";

    static float reflectionGain(boolean dim) {
        // Filament exposes the IBL at 1/(1.2 * 16² * 125) at ISO 100.
        // Three's window environment intensity is 2.4 before the same exposure control.
        return 2.4f * 38_400f / (dim ? DIM_IBL : DAY_IBL);
    }

    static float reflectance(float gain) {
        // The stock glTF program uses F0 = 0.16 * reflectance².
        return Math.min(1f, .5f * (float) Math.sqrt(Math.max(0f, gain)));
    }

    static boolean supported(JSONObject style) {
        if (!"BLEND".equals(style.optString("alphaMode")) || style.optBoolean("doubleSided")
                || style.has("normalTexture") || style.has("occlusionTexture")
                || style.has("emissiveTexture") || style.has("emissiveFactor")) return false;
        JSONObject pbr = style.optJSONObject("pbrMetallicRoughness");
        if (pbr == null || pbr.has("baseColorTexture") || pbr.has("metallicRoughnessTexture")) return false;
        JSONObject extensions = style.optJSONObject("extensions");
        if (extensions == null || extensions.length() == 0) return true;
        JSONObject coat = extensions.optJSONObject(CLEARCOAT);
        return extensions.length() == 1 && coat != null && !coat.has("clearcoatTexture")
                && !coat.has("clearcoatRoughnessTexture") && !coat.has("clearcoatNormalTexture");
    }

}
