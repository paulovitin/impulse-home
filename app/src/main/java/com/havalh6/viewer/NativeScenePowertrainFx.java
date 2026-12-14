package com.havalh6.viewer;

import com.google.android.filament.Box;
import com.google.android.filament.Colors;
import com.google.android.filament.Engine;
import com.google.android.filament.Material;
import com.google.android.filament.MaterialInstance;
import com.google.android.filament.RenderableManager;
import com.google.android.filament.Texture;
import com.google.android.filament.TransformManager;
import com.google.android.filament.gltfio.FilamentAsset;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.List;

final class NativeScenePowertrainFx {
    static final String CELL_MASK_LEVEL = "maskLevel";
    private static final int DRIVE = 0xff6ecfff;
    private static final int REGEN = 0xff33ffb8;
    private static final int COMBUSTION = 0xffff5a12;
    private static final int HIGH_VOLTAGE = 0xff58b8ff;

    private final Engine engine;
    private final FilamentAsset asset;
    private final NativeSceneGeometry geometry;
    private final JSONObject batteries;
    private final RenderableManager renderables;
    private final NativeScenePowerHalos halos;
    private final List<Cell> cells = new ArrayList<>();
    private List<Binding> iceMaterial = Collections.emptyList();
    private List<Binding> frontMotor = Collections.emptyList();
    private List<Binding> rearMotor = Collections.emptyList();
    private final Lane front = new Lane();
    private final Lane rear = new Lane();
    private List<Binding> junction = Collections.emptyList();
    private List<Binding> lid = Collections.emptyList();
    private List<Binding> caseShell = Collections.emptyList();
    private int junctionEntity;
    private Texture arrowTexture;
    private Material arrowMaterial;
    private Texture driveCableTexture;
    private Texture regenCableTexture;
    private Texture ringTexture;
    private Texture chargeText;
    private final NativeSceneGeometry.Quad[] chargeLabels = new NativeSceneGeometry.Quad[2];
    private int currentPercent = -1;
    private final float[] moduleTransform = new float[16];
    private NativeSceneGeometry.Quad ring;
    private String packKey;
    private final Set<String> fittedPacks = new HashSet<>();
    private ByteBuffer cellProgram;
    private Material cellMaterial;
    private NativeSceneModel model;
    private boolean active;

    private static final class Cell {
        final List<Binding> materials;
        float lastAlbedo = Float.NaN;
        float emission = Float.NaN;

        Cell(List<Binding> materials) {
            this.materials = materials;
        }
    }

    private static final class Binding {
        final int entity;
        final int primitive;
        final MaterialInstance original;
        final MaterialInstance effect;
        final boolean shapedCell;
        int glowColor;
        float glowStrength = Float.NaN;

        Binding(int entity, int primitive, MaterialInstance original, MaterialInstance effect, boolean shapedCell) {
            this.entity = entity;
            this.primitive = primitive;
            this.original = original;
            this.effect = effect;
            this.shapedCell = shapedCell;
        }
    }

    private static final class Lane {
        NativeScenePowerArrows arrows;
        NativeScenePowerPath path;
        NativeScenePowerCable cable;
        List<Binding> wire = Collections.emptyList();
    }

    NativeScenePowertrainFx(Engine engine, FilamentAsset asset, NativeSceneGeometry geometry, JSONObject manifest,
            ByteBuffer cellProgram, ByteBuffer arrowProgram) {
        this.engine = engine;
        this.asset = asset;
        this.geometry = geometry;
        this.cellProgram = cellProgram;
        if (arrowProgram != null) {
            try {
                arrowMaterial = new Material.Builder().payload(arrowProgram, arrowProgram.remaining()).build(engine);
            } catch (IllegalStateException | IllegalArgumentException unavailable) {
                // Keep the existing glTF blend on backends that reject the package.
            }
        }
        batteries = manifest.optJSONObject("batteries");
        renderables = engine.getRenderableManager();
        halos = new NativeScenePowerHalos(engine, geometry);
    }

    void initializeMaterials() {
        iceMaterial = bind("ICE", null);
        frontMotor = bind("Motor_P2", null);
        rearMotor = bind("Motor_P4", null);
    }

    void selectPack(String key, NativeSceneModel model) {
        if (model == this.model && key.equals(packKey)) return;
        this.model = model;
        if (!key.equals(packKey)) {
            unbindPack();
            packKey = key;
            JSONObject pack = batteries == null ? null : batteries.optJSONObject(key);
            JSONArray modules = pack == null ? null : pack.optJSONArray("modules");
            if (modules != null) {
                NativeScenePowerCell profile = NativeScenePowerCell.forPack(key);
                if (profile != null && cellProgram != null) {
                    try {
                        cellMaterial = new Material.Builder().payload(cellProgram, cellProgram.remaining()).build(engine);
                    } catch (IllegalStateException | IllegalArgumentException unavailable) {
                        // Fall back to the glTF material on backends that reject the package.
                    } finally {
                        cellProgram = null;
                    }
                }
                float[] shape = profile != null && cellMaterial != null
                        ? profile.shaderShape() : null;
                TransformManager transforms = engine.getTransformManager();
                boolean fitCells = fittedPacks.add(key);
                for (int i = 0; i < modules.length(); i++) {
                    String name = modules.optString(i);
                    cells.add(new Cell(bind(name, "batteryCell", profile, shape)));
                    if (!fitCells) continue;
                    int node = transforms.getInstance(asset.getFirstEntityByName(name));
                    if (node == 0) continue;
                    transforms.getTransform(node, moduleTransform);
                    for (int axis = 0; axis < 3; axis++) {
                        moduleTransform[axis] *= NativeScenePowerCell.WIDTH_SCALE;
                        moduleTransform[8 + axis] *= NativeScenePowerCell.LENGTH_SCALE;
                    }
                    transforms.setTransform(node, moduleTransform);
                }
            }
            JSONObject nodes = pack == null ? null : pack.optJSONObject("nodes");
            if (nodes != null) {
                front.wire = bind(nodes.optString("hvFront", ""), "hv");
                rear.wire = bind(nodes.optString("hvRear", ""), "hv");
                String junctionName = nodes.optString("junction", "");
                junction = bind(junctionName, null);
                junctionEntity = junctionName.isEmpty() ? 0 : asset.getFirstEntityByName(junctionName);
                caseShell = bind(nodes.optString("case", ""), null);
                lid = bind(nodes.optString("lid", ""), null);
                // The Web version matches the pack case to the rig's front subframe finish.
                for (Binding binding : caseShell) {
                    binding.effect.setParameter("baseColorFactor", .42326767f, .462077f, .5149177f, 1f);
                    binding.effect.setParameter("metallicFactor", .82f);
                    binding.effect.setParameter("roughnessFactor", .95f);
                    binding.effect.setParameter("emissiveFactor", 0f, 0f, 0f);
                }
                for (Binding binding : lid) {
                    binding.effect.setParameter("baseColorFactor", Colors.RgbaType.SRGB, 20f / 255, 26f / 255, 32f / 255, 1f);
                    binding.effect.setParameter("metallicFactor", .25f);
                    binding.effect.setParameter("roughnessFactor", .90f);
                    binding.effect.setParameter("emissiveFactor", 0f, 0f, 0f);
                }
            }
            JSONObject paths = pack == null ? null : pack.optJSONObject("paths");
            front.path = paths == null ? null : NativeScenePowerPath.parse(paths.optJSONArray("hvFront"));
            rear.path = paths == null ? null : NativeScenePowerPath.parse(paths.optJSONArray("hvRear"));
        }
        halos.fit(0, asset.getFirstEntityByName("ICE"));
        halos.fit(1, asset.getFirstEntityByName("Motor_P2"));
        halos.fit(2, "phev34".equals(key) ? asset.getFirstEntityByName("Motor_P4") : 0);
        halos.fit(3, junctionEntity);
        if (chargeText != null) positionChargeLabels();
    }

    private List<Binding> bind(String name, String materialName) {
        return bind(name, materialName, null, null);
    }

    private List<Binding> bind(String name, String materialName, NativeScenePowerCell profile, float[] shape) {
        if (name.isEmpty()) return Collections.emptyList();
        List<Binding> result = new ArrayList<>();
        int entity = asset.getFirstEntityByName(name);
        int instance = renderables.getInstance(entity);
        if (instance == 0) return result;
        boolean compatible = false;
        if (shape != null) {
            Box bounds = renderables.getAxisAlignedBoundingBox(instance, null);
            compatible = profile.matches(bounds.getCenter(), bounds.getHalfExtent());
        }
        try {
            int count = renderables.getPrimitiveCount(instance);
            for (int primitive = 0; primitive < count; primitive++) {
                MaterialInstance original = renderables.getMaterialInstanceAt(instance, primitive);
                if (materialName != null && !materialName.equalsIgnoreCase(original.getName())) continue;
                if (!original.getMaterial().hasParameter("emissiveFactor")) continue;
                MaterialInstance effect = compatible ? cellMaterial.createInstance(name) : null;
                boolean shapedCell = effect != null;
                if (!shapedCell) effect = MaterialInstance.duplicate(original, name);
                if (effect == null) continue;
                Binding binding = new Binding(entity, primitive, original, effect, shapedCell);
                result.add(binding);
                if (shapedCell) {
                    effect.setParameter("shape", shape[0], shape[1], shape[2], shape[3]);
                    effect.setParameter("power", 0f, 0f);
                    effect.setParameter(CELL_MASK_LEVEL, -1f);
                } else {
                    if (effect.getMaterial().hasParameter("emissiveStrength")) effect.setParameter("emissiveStrength", 1f);
                    if ("batteryCell".equals(materialName)) {
                        effect.setParameter("metallicFactor", 0f);
                        if (effect.getMaterial().hasParameter(NativeSceneWindowGlass.REFLECTANCE)) {
                            effect.setParameter(NativeSceneWindowGlass.REFLECTANCE, 0f);
                        }
                    }
                }
                renderables.setMaterialInstanceAt(instance, primitive, effect);
            }
        } catch (RuntimeException failure) {
            try {
                unbind(result);
            } catch (RuntimeException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
        return result;
    }

    private void unbind(List<Binding> bindings) {
        for (Binding binding : bindings) {
            int instance = renderables.getInstance(binding.entity);
            if (instance != 0) renderables.setMaterialInstanceAt(instance, binding.primitive, binding.original);
            engine.destroyMaterialInstance(binding.effect);
        }
    }

    private void unbindPack() {
        for (Cell cell : cells) unbind(cell.materials);
        cells.clear();
        unbind(front.wire);
        unbind(rear.wire);
        unbind(junction);
        unbind(lid);
        unbind(caseShell);
        junctionEntity = 0;
        clearCable(front);
        clearCable(rear);
        front.wire = rear.wire = junction = lid = caseShell = Collections.emptyList();
    }

    private void clearCable(Lane lane) {
        if (lane.cable != null) lane.cable.release();
        lane.cable = null;
    }

    void setActive(boolean active) {
        if (this.active == active) return;
        this.active = active;
        if (active) return;
        hideLane(front);
        hideLane(rear);
        halos.hide();
        for (NativeSceneGeometry.Quad label : chargeLabels) geometry.visible(label, false);
        geometry.visible(ring, false);
    }

    int maskCellCount() { return cells.size(); }

    int maskCellIndex(int entity, int primitive) {
        for (int i = 0; i < cells.size(); i++) {
            List<Binding> bindings = cells.get(i).materials;
            for (int j = 0; j < bindings.size(); j++) {
                Binding binding = bindings.get(j);
                if (binding.entity == entity && binding.primitive == primitive) return i;
            }
        }
        return -1;
    }

    float maskCellEmission(int index) {
        float emission = cells.get(index).emission;
        return active && Float.isFinite(emission) ? emission : 0f;
    }

    void update(long elapsedMs, int combustion, int frontFlow, int rearFlow, boolean charging,
            int packDirection, float soc, float[] viewer, float[] cameraBack) {
        if (!active || model == null) return;
        float seconds = elapsedMs / 1000f;
        float pulse = .65f + .35f * (float) Math.sin(seconds * 3.4);
        glow(iceMaterial, COMBUSTION, combustion == 0 ? 0 : pulse * .50f);
        glow(frontMotor, frontFlow < 0 ? REGEN : DRIVE, frontFlow == 0 ? 0 : pulse * .75f);
        glow(rearMotor, rearFlow < 0 ? REGEN : DRIVE, rearFlow == 0 ? 0 : pulse * .75f);
        boolean powerFlow = charging || frontFlow != 0 || rearFlow != 0;
        glow(front.wire, HIGH_VOLTAGE, NativeScenePowerMotion.xrayWireEmission(frontFlow, powerFlow));
        glow(rear.wire, HIGH_VOLTAGE, NativeScenePowerMotion.xrayWireEmission(rearFlow, powerFlow));
        glow(junction, HIGH_VOLTAGE, powerFlow ? .57f : 0f);
        halos.camera(viewer);
        float opacity = pulse * .14f;
        halos.update(0, COMBUSTION, combustion == 0 ? 0f : opacity);
        halos.update(1, frontFlow < 0 ? REGEN : DRIVE, frontFlow == 0 ? 0f : opacity);
        halos.update(2, rearFlow < 0 ? REGEN : DRIVE, rearFlow == 0 ? 0f : opacity);
        halos.update(3, HIGH_VOLTAGE, powerFlow ? opacity * .55f : 0f);
        paintCells(seconds, soc, packDirection, combustion != 0 && packDirection == 0);
        animateLane(front, charging ? 0 : frontFlow, elapsedMs, cameraBack);
        animateLane(rear, charging ? 0 : rearFlow, elapsedMs, cameraBack);
        showChargeLabel(charging ? soc : Float.NaN, viewer[2]);
        showChargingRing(charging, seconds);
    }

    private void paintCells(float seconds, float soc, int direction, boolean engineIdle) {
        int edge = NativeScenePowerMotion.xrayCellEdge(cells.size(), soc);
        int lit = NativeScenePowerMotion.xrayLitModules(cells.size(), soc);
        boolean blink = engineIdle || direction < 0;
        float edgeGain = blink ? NativeScenePowerMotion.xrayEdgeBlink(seconds) : 1f;
        for (int i = 0; i < cells.size(); i++) {
            Cell cell = cells.get(i);
            boolean visible = i < lit;
            boolean blinkCell = blink && i == edge;
            float gain = visible ? 1f : 0f;
            if (visible) {
                if (direction > 0) gain = NativeScenePowerMotion.xraySupplyChase(seconds, i, lit);
                else if (direction < 0) gain = NativeScenePowerMotion.xrayChargeWave(seconds, i, lit);
                if (blinkCell) gain *= edgeGain;
            }
            float albedo = !visible ? -1f : Math.min(1f, direction > 0 ? gain : blinkCell ? edgeGain : 1f);
            float emission = gain * .76f;
            if (cell.lastAlbedo == albedo && cell.emission == emission) continue;
            for (int j = 0; j < cell.materials.size(); j++) {
                Binding binding = cell.materials.get(j);
                if (binding.shapedCell) {
                    if (cell.emission != emission || (cell.lastAlbedo >= 0f) != visible) {
                        binding.effect.setParameter("power", gain, visible ? 1f : 0f);
                    }
                    continue;
                }
                if (cell.lastAlbedo != albedo) {
                    if (visible) {
                        binding.effect.setParameter("baseColorFactor", 4f * albedo / 255, 20f * albedo / 255, 11f * albedo / 255, 1f);
                    } else {
                        binding.effect.setParameter("baseColorFactor", 3f / 255, 5f / 255, 10f / 255, 1f);
                    }
                    if ((cell.lastAlbedo < 0) != (albedo < 0) || Float.isNaN(cell.lastAlbedo)) {
                        binding.effect.setParameter("roughnessFactor", visible ? .55f : .95f);
                    }
                }
                if (cell.emission != emission) binding.effect.setParameter("emissiveFactor", 0f, emission, 0f);
            }
            cell.lastAlbedo = albedo;
            cell.emission = emission;
        }
    }

    private static void glow(List<Binding> parts, int color, float strength) {
        float r = ((color >>> 16) & 255) / 255f * strength;
        float g = ((color >>> 8) & 255) / 255f * strength;
        float b = (color & 255) / 255f * strength;
        for (int i = 0; i < parts.size(); i++) {
            Binding binding = parts.get(i);
            if (binding.glowStrength == strength && (strength == 0f || binding.glowColor == color)) continue;
            binding.effect.setParameter("emissiveFactor", r, g, b);
            binding.glowStrength = strength;
            binding.glowColor = color;
        }
    }

    private void animateLane(Lane lane, int direction, long elapsedMs, float[] cameraBack) {
        if (lane.path == null || direction == 0) {
            hideLane(lane);
            return;
        }
        Texture cableTexture = cableTexture(direction);
        if (lane.cable == null) lane.cable = NativeScenePowerCable.build(engine, geometry, asset.getRoot(), lane.path, cableTexture);
        if (lane.cable != null) lane.cable.show(cableTexture);
        if (arrowTexture == null) arrowTexture = NativeScenePowerArrows.atlas(engine, geometry);
        if (lane.arrows == null) lane.arrows = new NativeScenePowerArrows(engine, geometry, asset.getRoot(), arrowTexture, arrowMaterial);
        lane.arrows.show(lane.path, direction, elapsedMs, cameraBack);
    }

    private Texture cableTexture(int direction) {
        if (direction < 0) {
            if (regenCableTexture == null) regenCableTexture = NativeScenePowerCable.texture(engine, geometry, direction);
            return regenCableTexture;
        }
        if (driveCableTexture == null) driveCableTexture = NativeScenePowerCable.texture(engine, geometry, direction);
        return driveCableTexture;
    }

    private void hideLane(Lane lane) {
        if (lane.cable != null) lane.cable.hide();
        if (lane.arrows != null) lane.arrows.hide();
    }

    private void showChargeLabel(float soc, float viewerZ) {
        boolean visible = Float.isFinite(soc);
        if (chargeText == null && visible) {
            chargeText = geometry.texture(192, 112);
            for (int i = 0; i < chargeLabels.length; i++) {
                chargeLabels[i] = geometry.quad("Battery charge label", chargeText, true);
            }
            positionChargeLabels();
        }
        if (chargeText == null) return;
        if (visible) {
            int percent = Math.round(soc);
            if (currentPercent != percent) {
                geometry.setChargeText(chargeText, percent + "%");
                currentPercent = percent;
            }
        }
        geometry.visible(chargeLabels[0], visible && viewerZ >= model.axleMidZ);
        geometry.visible(chargeLabels[1], visible && viewerZ < model.axleMidZ);
    }

    private void positionChargeLabels() {
        float scale = model.unitsPerMeter;
        for (int side = 0; side < chargeLabels.length; side++) {
            float z = model.axleMidZ + (side == 0 ? 1.70f * scale : -1.70f * scale);
            geometry.place(chargeLabels[side], model.axleMidX, model.ground + .021f * scale, z,
                    1.55f * scale, .88f * scale, -90, side == 0 ? 0 : 180, 0);
        }
    }

    private void showChargingRing(boolean charging, float seconds) {
        if (ring == null && charging) {
            ringTexture = geometry.chargeRing();
            ring = geometry.quad("Charging ring", ringTexture, true);
        }
        geometry.visible(ring, charging);
        if (ring == null || !charging) return;
        float scale = model.unitsPerMeter;
        float diameter = NativeScenePowerMotion.xrayRingDiameter(seconds) * scale;
        geometry.place(ring, model.axleMidX, model.ground + .02f * scale, model.axleMidZ,
                diameter, diameter, -90, 0, 0);
        ring.material.setParameter("baseColorFactor", 1f, 1f, 1f, NativeScenePowerMotion.xrayRingOpacity(seconds));
    }

    void release() {
        halos.release();
        unbind(iceMaterial);
        unbind(frontMotor);
        unbind(rearMotor);
        unbindPack();
        if (cellMaterial != null) engine.destroyMaterial(cellMaterial);
        if (front.arrows != null) front.arrows.release();
        if (rear.arrows != null) rear.arrows.release();
        if (arrowMaterial != null) engine.destroyMaterial(arrowMaterial);
        for (NativeSceneGeometry.Quad label : chargeLabels) geometry.destroy(label);
        if (chargeText != null) engine.destroyTexture(chargeText);
        geometry.destroy(ring);
        if (arrowTexture != null) engine.destroyTexture(arrowTexture);
        if (driveCableTexture != null) engine.destroyTexture(driveCableTexture);
        if (regenCableTexture != null) engine.destroyTexture(regenCableTexture);
        if (ringTexture != null) engine.destroyTexture(ringTexture);
    }
}
