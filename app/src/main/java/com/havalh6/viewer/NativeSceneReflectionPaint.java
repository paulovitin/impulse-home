package com.havalh6.viewer;

import android.content.res.AssetManager;

import com.google.android.filament.Engine;
import com.google.android.filament.Material;
import com.google.android.filament.MaterialInstance;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.Iterator;

final class NativeSceneReflectionPaint {
    static final String PHASE = "impulseFlowPhase";
    private static final String COAT = "KHR_materials_clearcoat";
    private static final String SPECULAR = "KHR_materials_specular";
    private static final String IOR = "KHR_materials_ior";

    private final Engine engine;
    private final AssetManager assets;
    private Material base;
    private Material specular;

    NativeSceneReflectionPaint(Engine engine, AssetManager assets) {
        this.engine = engine;
        this.assets = assets;
    }

    static boolean isPaint(String label) {
        return (label.startsWith("body") && label.matches("body(?:\\.\\d+)?")) || label.equals("roof")
                || label.equals("car_body_metal_discoloration.001");
    }

    static float advance(float phase, float kmh, float seconds) {
        return (phase + kmh * Math.min(0.1f, seconds) * 0.0075f) % 2f;
    }

    static void restoreColor(MaterialInstance paint, JSONObject source) {
        JSONObject pbr = source == null ? null : source.optJSONObject("pbrMetallicRoughness");
        JSONArray color = pbr == null ? null : pbr.optJSONArray("baseColorFactor");
        paint.setParameter("baseColorFactor", component(color, 0), component(color, 1), component(color, 2), component(color, 3));
    }

    MaterialInstance create(JSONObject source) throws IOException {
        JSONObject coat = extension(source, COAT);
        JSONObject spec = extension(source, SPECULAR);
        Material material = material(spec != null);
        MaterialInstance paint = material.createInstance(source.optString("name"));
        restoreColor(paint,source);
        paint.setParameter("clearCoatFactor", get(coat, "clearcoatFactor", 0));
        paint.setParameter("clearCoatRoughnessFactor", get(coat, "clearcoatRoughnessFactor", 0));
        if (spec != null) {
            JSONArray colorFactor = spec.optJSONArray("specularColorFactor");
            paint.setParameter("ior", get(extension(source, IOR), "ior", 1.5f));
            paint.setParameter("specularStrength", get(spec, "specularFactor", 1));
            paint.setParameter("specularColorFactor", component(colorFactor, 0),
                    component(colorFactor, 1), component(colorFactor, 2));
        } else paint.setParameter("reflectance", 0.5f);
        return paint;
    }

    private Material material(boolean useSpecular) throws IOException {
        Material current = useSpecular ? specular : base;
        if (current != null) return current;
        String file = useSpecular ? "paint-flow-specular.filamat" : "paint-flow-base.filamat";
        try (InputStream input = assets.open("materials/" + file)) {
            ByteBuffer data = NativeSceneAssets.readImported(input);
            Material result = new Material.Builder().payload(data, data.remaining()).build(engine);
            if (useSpecular) specular = result;
            else base = result;
            return result;
        }
    }

    void release() {
        if (base != null) engine.destroyMaterial(base);
        if (specular != null) engine.destroyMaterial(specular);
    }

    static boolean supported(JSONObject material) {
        if (!"OPAQUE".equals(material.optString("alphaMode", "OPAQUE"))
                || material.has("normalTexture") || material.has("occlusionTexture")
                || material.has("emissiveTexture") || material.has("emissiveFactor")) return false;
        JSONObject pbr = material.optJSONObject("pbrMetallicRoughness");
        if (pbr == null || pbr.has("baseColorTexture") || pbr.has("metallicRoughnessTexture")) return false;
        JSONObject extensions = material.optJSONObject("extensions");
        if (extensions == null) return true;
        Iterator<String> keys = extensions.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (!COAT.equals(key) && !SPECULAR.equals(key) && !IOR.equals(key)) return false;
        }
        JSONObject coat = extensions.optJSONObject(COAT);
        JSONObject specular = extensions.optJSONObject(SPECULAR);
        if (coat != null && (coat.has("clearcoatTexture") || coat.has("clearcoatRoughnessTexture")
                || coat.has("clearcoatNormalTexture"))) return false;
        if (specular != null && (specular.has("specularTexture") || specular.has("specularColorTexture"))) return false;
        return !extensions.has(IOR) || specular != null;
    }

    private static JSONObject extension(JSONObject material, String name) {
        JSONObject extensions = material.optJSONObject("extensions");
        return extensions == null ? null : extensions.optJSONObject(name);
    }

    private static float get(JSONObject object, String key, float fallback) {
        return object == null ? fallback : (float) object.optDouble(key, fallback);
    }

    private static float component(JSONArray color, int i) {
        return color == null ? 1f : (float) color.optDouble(i, 1f);
    }
}
