package com.havalh6.viewer;

import com.google.android.filament.MaterialInstance;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;
import java.util.Map;

import static com.havalh6.viewer.NativeSceneState.BRAKE;
import static com.havalh6.viewer.NativeSceneState.FOG_FRONT;
import static com.havalh6.viewer.NativeSceneState.FOG_REAR;
import static com.havalh6.viewer.NativeSceneState.HIGH;
import static com.havalh6.viewer.NativeSceneState.LEFT;
import static com.havalh6.viewer.NativeSceneState.LOW;
import static com.havalh6.viewer.NativeSceneState.POSITION;
import static com.havalh6.viewer.NativeSceneState.POSITION_REAR;
import static com.havalh6.viewer.NativeSceneState.REVERSE;
import static com.havalh6.viewer.NativeSceneState.RIGHT;

final class NativeSceneLamp {
    private static final float FOG_STRENGTH = .58f;
    final MaterialInstance material;
    private int group;
    private final int turn;
    private final float lateralExtent;
    private final float[] rearColor;
    private boolean rearLit;
    private boolean rearColorApplied;
    private float strength;

    private NativeSceneLamp(MaterialInstance material, int group, int turn, float lateralExtent,
            float strength, float[] rearColor) {
        this.material = material;
        this.group = group;
        this.turn = turn;
        this.lateralExtent = lateralExtent;
        this.strength = strength;
        this.rearColor = rearColor;
    }

    static NativeSceneLamp bind(MaterialInstance material, String label, String name, float minZ,
            float maxZ, boolean gt, Map<String, float[]> rearColors) {
        switch (label) {
            case "headlightmain":
                if (name.equals("buildingmesh-00026")) {
                    return new NativeSceneLamp(material, FOG_FRONT, 0, 0, FOG_STRENGTH, null);
                }
                return new NativeSceneLamp(material, LOW, 0, Math.max(Math.abs(minZ), Math.abs(maxZ)), 4.8f, null);
            case "headlight high beam":
                return new NativeSceneLamp(material, HIGH, 0, 0, 6.5f, null);
            case "positionlight_front":
                int sides = gt ? LEFT | RIGHT : minZ + maxZ > 0 ? LEFT : RIGHT;
                return new NativeSceneLamp(material, POSITION, sides, 0, 1.6f, null);
            case "positionlight_rear":
                return new NativeSceneLamp(material, POSITION_REAR, 0, 0, .38f, null);
            case "brakelight":
                return new NativeSceneLamp(material, BRAKE, 0, 0, .90f, rearColors.get("brakelight"));
            case "reverselight":
                return new NativeSceneLamp(material, REVERSE, 0, 0, .40f, rearColors.get("reverselight"));
            case "light turn l":
                return new NativeSceneLamp(material, LEFT, LEFT, 0, 2.5f, null);
            case "light turn r":
                return new NativeSceneLamp(material, RIGHT, RIGHT, 0, 2.5f, null);
            case "fog front":
                return new NativeSceneLamp(material, FOG_FRONT, 0, 0, FOG_STRENGTH, null);
            case "reflecting red":
                return new NativeSceneLamp(material, FOG_REAR, 0, 0, 1.35f, null);
            default:
                return name.equals("51_trunk_map_c_b")
                        ? new NativeSceneLamp(material, BRAKE, 0, 0, .85f, rearColors.get("brakelight")) : null;
        }
    }

    static void splitHeadlights(List<NativeSceneLamp> lamps) {
        NativeSceneLamp inner = null;
        float nextExtent = Float.POSITIVE_INFINITY;
        for (NativeSceneLamp lamp : lamps) {
            if (lamp.group == HIGH) return;
            if (lamp.group != LOW) continue;
            if (inner == null || lamp.lateralExtent < inner.lateralExtent) {
                if (inner != null) nextExtent = inner.lateralExtent;
                inner = lamp;
            } else {
                nextExtent = Math.min(nextExtent, lamp.lateralExtent);
            }
        }
        if (inner == null) return;
        // HEV and PHEV share an export with already-separated inner and outer projectors.
        if (inner.lateralExtent < nextExtent && Float.isFinite(nextExtent)) {
            inner.group = HIGH;
            inner.strength = 6.5f;
        } else {
            for (NativeSceneLamp lamp : lamps) {
                if (lamp.group == LOW) lamp.group = LOW | HIGH;
            }
        }
    }

    int maskGroup() {
        return group;
    }

    static void prepareMaterial(String label, JSONObject material, Map<String, float[]> rearLampColors)
            throws JSONException {
        if (label.equals("brakelight") || label.equals("reverselight")) {
            rearLampColors.put(label, readBaseColor(material.optJSONObject("pbrMetallicRoughness")));
        } else if (label.equals("light turn l") || label.equals("light turn r")) {
            JSONObject pbr = material.optJSONObject("pbrMetallicRoughness");
            if (pbr == null) {
                pbr = new JSONObject();
                material.put("pbrMetallicRoughness", pbr);
            }
            float alpha = readBaseColor(pbr)[3];
            pbr.put("baseColorFactor", new JSONArray().put(.03).put(.015).put(0).put((double) alpha));
        }
    }

    private static float[] readBaseColor(JSONObject pbr) {
        JSONArray color = pbr == null ? null : pbr.optJSONArray("baseColorFactor");
        float[] rgba = {1f, 1f, 1f, 1f};
        if (color != null) {
            for (int i = 0; i < rgba.length; i++) rgba[i] = (float) color.optDouble(i, 1);
        }
        return rgba;
    }

    // Use the same tone-mapped white on both the factory and user-selected lenses.
    static void frontFog(MaterialInstance material, boolean on) {
        float value = on ? FOG_STRENGTH : 0f;
        material.setParameter("emissiveFactor", value*.95f, value*.96f, value);
    }

    void update(int flags, int blinking, int fogOverrides) {
        boolean on = group == POSITION
                ? NativeSceneState.showRunningLamp(flags, blinking, turn) : (flags & group) != 0;
        if ((fogOverrides & group) != 0) on = false;
        if (group == FOG_FRONT) {
            frontFog(material, on);
            return;
        }
        boolean amber = (flags & turn) != 0;
        float emission = on || amber ? strength : 0f;
        if (group == (LOW | HIGH) && (flags & HIGH) != 0) emission = 6.5f;
        boolean red = (group & (BRAKE | POSITION_REAR | FOG_REAR)) != 0;
        boolean white = group == REVERSE;
        material.setParameter("emissiveFactor", emission * (red || amber || white ? 1f : 0.77f),
                emission * (red ? 0f : amber ? 0.28f : white ? 1f : 0.9f),
                emission * (red ? 0f : amber ? 0.015f : 1f));

        if (rearColor != null && (!rearColorApplied || on != rearLit)) {
            rearColorApplied = true;
            rearLit = on;
            float scale = on ? 1f : .18f;
            material.setParameter("baseColorFactor", rearColor[0] * scale, rearColor[1] * scale,
                    rearColor[2] * scale, rearColor[3]);
        }
    }
}
