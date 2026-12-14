package com.havalh6.viewer;

import com.google.android.filament.Material;
import com.google.android.filament.MaterialInstance;

import org.json.JSONArray;
import org.json.JSONObject;

final class NativeSceneRimMaterial {
    private static final String COLOR = "baseColorFactor";
    private static final String METALLIC = "metallicFactor";
    private static final String ROUGHNESS = "roughnessFactor";

    final MaterialInstance instance;
    private final JSONObject pbr;
    private final boolean hasColor, hasMetallic, hasRoughness;

    NativeSceneRimMaterial(MaterialInstance original, JSONObject style) {
        Material material = original.getMaterial();
        hasColor = material.hasParameter(COLOR);
        hasMetallic = material.hasParameter(METALLIC);
        hasRoughness = material.hasParameter(ROUGHNESS);
        pbr = style != null && hasColor && hasMetallic && material.hasParameter(NativeSceneWindowGlass.REFLECTANCE)
                ? style.optJSONObject("pbrMetallicRoughness") : null;
        instance = MaterialInstance.duplicate(original, "Wheel finish");
    }

    static final class Reflection {
        final float colorScale, metallic, reflectance;

        Reflection(float gain, float metal, float brightestChannel) {
            float scale = 1f + (gain - 1f) * metal;
            // Preserve hue and keep RGB within the physical range at high gain.
            colorScale = Math.min(scale, brightestChannel > 0f ? 1f / brightestChannel : scale);
            metallic = gain * metal / scale;
            reflectance = NativeSceneWindowGlass.reflectance(gain * scale);
        }
    }

    static boolean supported(String name, JSONObject style) {
        boolean rim = name.equals("rim metal") || name.startsWith("car_metal_mirror_hub.")
                || name.startsWith("car_black_metal_hub.") || name.startsWith("car_black_b_metal_hub.");
        if (!rim || !"OPAQUE".equals(style.optString("alphaMode", "OPAQUE")) || style.has("normalTexture")
                || style.has("occlusionTexture") || style.has("emissiveTexture") || style.has("emissiveFactor")) return false;
        JSONObject pbr = style.optJSONObject("pbrMetallicRoughness");
        if (pbr == null || pbr.has("baseColorTexture") || pbr.has("metallicRoughnessTexture")) return false;
        JSONObject extensions = style.optJSONObject("extensions");
        if (extensions == null || extensions.length() == 0) return true;
        JSONObject emission = extensions.optJSONObject("KHR_materials_emissive_strength");
        return extensions.length() == 1 && emission != null && emission.optDouble("emissiveStrength", 1) == 0;
    }

    static float reflectionGain(boolean dim) {
        // Catalog rims keep Three's default envMapIntensity of 1, including under the dim cabin rig.
        return 38_400f / (dim ? NativeSceneWindowGlass.DIM_IBL : NativeSceneWindowGlass.DAY_IBL);
    }

    void apply(Integer color, float metallic, float roughness, float gain) {
        if (pbr != null) {
            JSONArray rgba = pbr.optJSONArray("baseColorFactor");
            float red = color == null ? channel(rgba, 0) : NativeAppearance.paintComponent(color, 16);
            float green = color == null ? channel(rgba, 1) : NativeAppearance.paintComponent(color, 8);
            float blue = color == null ? channel(rgba, 2) : NativeAppearance.paintComponent(color, 0);
            float metal = Float.isFinite(metallic) ? metallic : (float) pbr.optDouble(METALLIC, 1);
            Reflection reflection = new Reflection(gain, metal, Math.max(red, Math.max(green, blue)));
            instance.setParameter(COLOR, red * reflection.colorScale, green * reflection.colorScale,
                    blue * reflection.colorScale, color == null ? channel(rgba, 3) : 1f);
            instance.setParameter(METALLIC, reflection.metallic);
            instance.setParameter(NativeSceneWindowGlass.REFLECTANCE, reflection.reflectance);
        } else {
            if (color != null && hasColor) {
                instance.setParameter(COLOR, NativeAppearance.paintComponent(color, 16),
                        NativeAppearance.paintComponent(color, 8), NativeAppearance.paintComponent(color, 0), 1f);
            }
            if (Float.isFinite(metallic) && hasMetallic) instance.setParameter(METALLIC, metallic);
        }
        if (Float.isFinite(roughness) && hasRoughness) instance.setParameter(ROUGHNESS, roughness);
    }

    private static float channel(JSONArray rgba, int component) {
        return rgba == null ? 1f : (float) rgba.optDouble(component, 1);
    }

}
