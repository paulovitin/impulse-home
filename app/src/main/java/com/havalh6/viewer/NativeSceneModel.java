package com.havalh6.viewer;

import android.content.res.AssetManager;
import android.graphics.Color;
import android.opengl.Matrix;
import android.util.Log;

import com.google.android.filament.Box;
import com.google.android.filament.Colors;
import com.google.android.filament.Engine;
import com.google.android.filament.Material;
import com.google.android.filament.MaterialInstance;
import com.google.android.filament.gltfio.MaterialProvider;
import com.google.android.filament.RenderableManager;
import com.google.android.filament.Scene;
import com.google.android.filament.Texture;
import com.google.android.filament.TransformManager;
import com.google.android.filament.gltfio.FilamentAsset;
import com.google.android.filament.gltfio.FilamentInstance;

import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

final class NativeSceneModel {
    private static final String[] CORNERS = {"FL", "FR", "RL", "RR"};
    private static final String[] HEV_WINDOWS = {"Window_FL", "Window__FR", "Window_BL", "Window_BR"};
    private static final String[] GT_WINDOWS = {"26_LF_door_glass", "37_RF_door_glass", "32_LB_door_glass", "43_RB_door_glass"};
    // Filament looks up the original, case-sensitive GLB node names.
    private static final String[] GT_DOORS = {"02_car_LF_door", "04_car_RF_door", "03_car_LB_door", "05_car_RB_door"};
    private static final String[] GT_TRUNK = {"06_car_trunk", "06_car_trunk_cfrp", "06_car_trunk_PHEV",
            "06_car_trunk_mirror", "06_car_trunk_mirror_GT", "06_car_trunk_plastic",
            "11_trunk_licence_map_c", "51_trunk_map_c", "54_trunk_glass", "57_trunk_plastic",
            "62_trunk_line_plastic", "Rear Headlight Center (Internals #1).001", "51_trunk_map_c_b",
            "64_rod_plastic", "52_trunk_inner_map_c"};
    private static final Pattern[] GT_SIDES = {
            Pattern.compile("(?:^|_)(?:lf|fl)(?:_|$)"), Pattern.compile("(?:^|_)(?:rf|fr)(?:_|$)"),
            Pattern.compile("(?:^|_)(?:lb|rl)(?:_|$)"), Pattern.compile("(?:^|_)(?:rb|rr)(?:_|$)")
    };
    private static final String[][] HEV_MIRROR = {
            {"BuildingMesh-00045", "BuildingMesh-00075", "BuildingMesh-00094"},
            {"BuildingMesh-00031", "BuildingMesh-00076", "BuildingMesh-00095"}
    };

    final FilamentAsset asset;
    final NativeSceneGeometry.Bounds bounds = new NativeSceneGeometry.Bounds();
    final Wheel[] wheels = {new Wheel(), new Wheel(), new Wheel(), new Wheel()};
    final float ground;
    final float unitsPerMeter;
    final float axleMidX;
    final float axleMidZ;
    final boolean gt;
    final FilamentAsset wheelDonor;
    final float[] hotspotPositions = new float[(NativeSceneState.XRAY + 1) * 3];
    private final NativeSceneGeometry.Bounds headlights = new NativeSceneGeometry.Bounds();
    private final float[] openingShadowAnchors = new float[5 * 3];
    private final float[] shadowProgress = new float[5];
    private final NativeSceneGeometry.Quad[] openingShadows = new NativeSceneGeometry.Quad[5];
    private Texture openingShadowTexture;
    private NativeSceneGroundShadow openingShadowOptions;
    private float openingShadowRide;

    private final Engine engine;
    private final Scene scene;
    private final TransformManager transforms;
    private final RenderableManager renderables;
    private final NativeTyreVariants tyreVariants;
    private final NativeSceneGeometry geometry;
    private final int root;
    private final float[] matrix = new float[16];
    private final float[] other = new float[16];
    private final float[] inverse = new float[16];
    private final int[] chassis;
    private final int[] rolling;
    private final int[] intrinsic;
    private final List<Integer> pivotEntities = new ArrayList<>();
    private final List<MaterialInstance> paint = new ArrayList<>();
    private final Map<String, JSONObject> reflectionStyles;
    private final List<MaterialBinding> flowBindings = new ArrayList<>();
    private final List<MaterialInstance> flowInstances = new ArrayList<>();
    private final List<MaterialInstance> brakePaint = new ArrayList<>();
    private final List<Glass> glass = new ArrayList<>();
    private final List<NativeSceneLamp> lamps = new ArrayList<>();
    private final Map<Long, Integer> lampMaskGroups = new HashMap<>();
    private final Motion[] doors = new Motion[5];
    private final Motion[] windows = new Motion[4];
    private final Motion[] mirrors = new Motion[2];
    private final Motion roof;
    private final NativeSceneGeometry.Bounds roofBounds;
    private final NativeSceneGeometry.Quad shade;
    private final NativeSceneGeometry.Quad curtainFrame;
    private final NativeSceneGeometry.Quad frontPlate;
    private final NativeSceneGeometry.Quad rearPlate;
    private float appliedSteer = Float.NaN;
    private float appliedRoll = Float.NaN;
    private float appliedHeight = Float.NaN;
    private float appliedShade = Float.NaN;
    private float shadeWidth;
    private float appliedBlur = -1f;
    private float appliedShutterMix;
    private float appliedShutterArc;
    private float appliedLightRoll;
    private Texture sharpRim;
    private Texture bakedRim;
    private Texture rimLight;
    private float rimBaseGain;
    private NativeSceneWheelBlur wheelBlur;
    private float blurRestRoll;
    private boolean blurHidesSpokes;
    private boolean blurHidesBrakes;
    private boolean appliedGhost;
    private NativeGhostFallback fallback;
    private boolean hasPlate;
    private int appliedLights = -1;
    private int appliedBlinking = -1;
    private NativeSceneGtRunningLights gtRunningLights;
    private AssetManager fogAssets;
    private NativeSceneFog fog;
    private String fogSettings = "";
    private int lampMaskRevision;

    private static final class MaterialBinding {
        final int entity;
        final int primitive;
        final MaterialInstance original;

        MaterialBinding(int entity, int primitive, MaterialInstance original) {
            this.entity = entity;
            this.primitive = primitive;
            this.original = original;
        }

        void set(RenderableManager renderables, MaterialInstance material) {
            // Filament compacts its component storage when another entity is destroyed.
            int renderable = renderables.getInstance(entity);
            if (renderable != 0) renderables.setMaterialInstanceAt(renderable, primitive, material);
        }
    }

    static final class Wheel {
        final NativeSceneGeometry.Bounds tyre = new NativeSceneGeometry.Bounds();
        final List<Integer> brakes = new ArrayList<>();
        final List<float[]> brakeRest = new ArrayList<>();
        final List<Integer> rolling = new ArrayList<>();
        int steerPivot;
        int rollPivot;
        float rimFace;
        float rimRadius;
        float blurLightHandedness;
        int[] rimEntities = new int[0];
        NativeSceneGeometry.Quad blur;
        NativeSceneGeometry.Quad attachedBand;
    }

    private static final class Part {
        final int entity;
        final String name;
        final NativeSceneGeometry.Bounds bounds;
        boolean tire;
        NativeTyreVariants.Group tyreRings;
        boolean rim;
        boolean brake;

        Part(int entity, String name, NativeSceneGeometry.Bounds bounds) {
            this.entity = entity;
            this.name = name;
            this.bounds = bounds;
        }
    }

    private static final class Motion {
        final int entity;
        final float[] rest;
        final float distance;
        float applied = Float.NaN;

        Motion(int entity, float[] rest, float distance) {
            this.entity = entity;
            this.rest = rest;
            this.distance = distance;
        }
    }

    private static final class Glass {
        final MaterialInstance material;
        final float[] color;
        final boolean adjustableReflection;
        final MaterialBinding windshieldBinding;

        Glass(MaterialInstance material, float[] color, boolean adjustableReflection,
                MaterialBinding windshieldBinding) {
            this.material = material;
            this.color = color;
            this.adjustableReflection = adjustableReflection;
            this.windshieldBinding = windshieldBinding;
        }
    }

    NativeSceneModel(Engine engine, Scene scene, NativeSceneGeometry geometry, FilamentAsset asset,
            NativeSceneAssets source, String trim, Texture plateTexture, FilamentAsset donor) {
        this.engine = engine;
        this.scene = scene;
        this.geometry = geometry;
        this.asset = asset;
        reflectionStyles = source.reflectionPaint;
        gt = "gt".equals(trim);
        root = asset.getRoot();
        transforms = engine.getTransformManager();
        renderables = engine.getRenderableManager();

        List<Part> parts = inspect(source.glass, source.reflectionGlass, source.rearLampColors);
        NativeSceneLamp.splitHeadlights(lamps);
        for (NativeSceneLamp lamp : lamps) {
            int group = lamp.maskGroup();
            if (group != 0) lampMaskGroups.put(lamp.material.getNativeObject(), group);
        }
        if (gtRunningLights != null) gtRunningLights.setCenter(bounds.z());
        List<Integer> body = new ArrayList<>();
        List<Integer> moving = new ArrayList<>();
        List<Integer> builtIn = new ArrayList<>();
        List<NativeTyreVariants.Group> tyreGroups = new ArrayList<>();
        wheelDonor = gt && donor != null && inheritWheels(donor, parts) ? donor : null;
        for (Part part : parts) {
            Wheel wheel = wheels[corner(part.bounds)];
            if (part.tire) {
                if (wheelDonor == null) wheel.tyre.include(part.bounds);
                tyreGroups.add(part.tyreRings);
            }
            if (part.tire || part.rim || part.brake) {
                (part.brake ? wheel.brakes : wheel.rolling).add(part.entity);
                (part.rim ? builtIn : moving).add(part.entity);
            } else {
                body.add(part.entity);
            }
        }
        chassis = ints(body);
        rolling = ints(moving);
        intrinsic = ints(builtIn);
        tyreVariants = new NativeTyreVariants(scene, tyreGroups);
        float tyreGround = Float.POSITIVE_INFINITY;
        int wheelCount = 0;
        for (Wheel wheel : wheels) {
            if (!wheel.tyre.valid()) continue;
            wheelCount++;
            tyreGround = Math.min(tyreGround, wheel.tyre.minY);
            makeWheelPivots(wheel);
        }
        ground = wheelCount == 0 ? bounds.minY : tyreGround;
        if (wheelCount == 4) {
            float front = (wheels[0].tyre.x() + wheels[1].tyre.x()) / 2;
            float rear = (wheels[2].tyre.x() + wheels[3].tyre.x()) / 2;
            unitsPerMeter = Math.abs(rear - front) / 2.738f;
            axleMidX = (front + rear) / 2;
            axleMidZ = (wheels[0].tyre.z() + wheels[1].tyre.z() + wheels[2].tyre.z() + wheels[3].tyre.z()) / 4;
        } else {
            unitsPerMeter = Math.max(bounds.width(), bounds.depth()) / 4.653f;
            axleMidX = bounds.x();
            axleMidZ = bounds.z();
        }
        makeOpeningPivots(parts);

        int frontRoof = find(gt ? "15_car_top_glass" : "Sunroof_Front");
        int rearRoof = find(gt ? "15_car_top_glass_2" : "Sunroof_Back");
        roofBounds = new NativeSceneGeometry.Bounds();
        if (frontRoof != 0) roofBounds.include(getBounds(frontRoof));
        if (rearRoof != 0) roofBounds.include(getBounds(rearRoof));
        float roofTravel = 0.60f;
        if (gt && frontRoof != 0) {
            float[] half = renderables.getAxisAlignedBoundingBox(renderables.getInstance(frontRoof), null)
                    .getHalfExtent();
            roofTravel = Math.max(half[0], half[2]) * 0.90f;
        }
        roof = motion(frontRoof, roofTravel);
        shade = roofBounds.valid() ? geometry.roofCurtain() : null;
        curtainFrame = !gt && shade != null ? geometry.curtainFrame(
                roofBounds.width() * NativeAppearance.CURTAIN_SCALE,
                roofBounds.depth() * NativeAppearance.CURTAIN_SCALE) : null;
        if (curtainFrame != null) {
            geometry.place(curtainFrame, roofBounds.x(), roofBounds.minY - NativeAppearance.CURTAIN_LOWERING
                    + .001f, roofBounds.z(), 1, 1, -90, 0, root);
            geometry.visible(curtainFrame, true);
        }
        makeHotspots();
        makeOpeningShadowAnchors();

        frontPlate = plate(gt ? "11_licence_map_c" : "BuildingMesh-00085", true, plateTexture, source.plateFrames);
        rearPlate = plate(gt ? "11_trunk_licence_map_c" : "BuildingMesh-00084", false, plateTexture, source.plateFrames);
        bindWindshieldGlass();
        scene.addEntities(chassis);
        scene.addEntities(rolling);
        scene.addEntities(intrinsic);
        tyreVariants.select(Float.NaN);
    }

    private void makeHotspots() {
        float engineX = headlights.valid() && headlights.x() < bounds.x()
                ? headlights.x() : bounds.minX + bounds.width() * 0.10f;
        placeHotspot(NativeSceneState.XRAY, engineX, bounds.minY + bounds.height() * 0.48f, bounds.z());
        for (int i = 0; i < 4; i++) {
            Motion window = windows[i];
            if (window == null) continue;
            NativeSceneGeometry.Bounds pane = getBounds(window.entity);
            placeHotspot(NativeSceneState.WINDOWS + i, pane.x(), pane.y(), pane.z());
            if (doors[i] != null) placeHotspot(i, pane.x(), pane.minY - 0.20f * unitsPerMeter, pane.z());
        }
        if (doors[NativeSceneState.TRUNK] != null) {
            int hinge = transforms.getInstance(doors[NativeSceneState.TRUNK].entity);
            transforms.getWorldTransform(hinge, matrix);
            placeHotspot(NativeSceneState.TRUNK, Math.min(bounds.maxX, matrix[12] + bounds.width() * 0.08f),
                    matrix[13] - bounds.height() * 0.10f, matrix[14]);
        }
        if (roof != null) placeHotspot(NativeSceneState.ROOF, roofBounds.x() - roofBounds.width() * 0.22f,
                roofBounds.maxY, roofBounds.z());
        if (shade != null) placeHotspot(NativeSceneState.SHADE, roofBounds.x() + roofBounds.width() * 0.22f,
                roofBounds.maxY, roofBounds.z());
        if (mirrors[0] != null || mirrors[1] != null) {
            placeHotspot(NativeSceneState.MIRRORS, bounds.minX + bounds.width() * 0.32f,
                    ground + bounds.height() * 0.69f, bounds.z());
        }
    }

    private void placeHotspot(int panel, float x, float y, float z) {
        int p = panel * 3;
        hotspotPositions[p] = x;
        hotspotPositions[p + 1] = y;
        hotspotPositions[p + 2] = z;
    }

    private void makeOpeningShadowAnchors() {
        for (int panel = 0; panel < doors.length; panel++) {
            Motion motion = doors[panel];
            if (motion == null) continue;
            int source = (panel == NativeSceneState.TRUNK ? panel : NativeSceneState.WINDOWS + panel) * 3;
            int pivot = transforms.getInstance(motion.entity);
            transforms.getWorldTransform(pivot, matrix);
            float x = hotspotPositions[source];
            float y = hotspotPositions[source + 1] - bounds.height() * 0.17f;
            float z = hotspotPositions[source + 2];
            if (x == 0 && hotspotPositions[source + 1] == 0 && z == 0) {
                x = matrix[12] + 0.34f * unitsPerMeter;
                y = matrix[13];
                z = matrix[14];
            }
            if (!Matrix.invertM(inverse, 0, matrix, 0)) continue;
            int anchor = panel * 3;
            openingShadowAnchors[anchor] = inverse[0] * x + inverse[4] * y + inverse[8] * z + inverse[12];
            openingShadowAnchors[anchor + 1] = inverse[1] * x + inverse[5] * y + inverse[9] * z + inverse[13];
            openingShadowAnchors[anchor + 2] = inverse[2] * x + inverse[6] * y + inverse[10] * z + inverse[14];
        }
    }

    void updateOpeningShadows(NativeSceneState state, NativeSceneGroundShadow options) {
        boolean placementChanged = openingShadowOptions != options || openingShadowRide != appliedHeight;
        openingShadowOptions = options;
        openingShadowRide = appliedHeight;
        for (int panel = 0; panel < doors.length; panel++) {
            Motion motion = doors[panel];
            if (motion == null) continue;
            float level = appliedGhost ? 0f : state.opening[panel];
            if (!placementChanged && shadowProgress[panel] == level) continue;
            shadowProgress[panel] = level;
            NativeSceneGeometry.Quad shadow = openingShadows[panel];
            float opacity = options.openingOpacity(level);
            if (opacity == 0) {
                geometry.visible(shadow, false);
                continue;
            }
            if (shadow == null) {
                if (openingShadowTexture == null) openingShadowTexture = geometry.gradient(4, 9, 18, 0.84f, 1.9f);
                openingShadows[panel] = shadow = geometry.quad("Open panel shadow", openingShadowTexture, true);
            }
            if (shadow == null) continue;
            transforms.getWorldTransform(transforms.getInstance(motion.entity), matrix);
            int anchor = panel * 3;
            float ax = openingShadowAnchors[anchor];
            float ay = openingShadowAnchors[anchor + 1];
            float az = openingShadowAnchors[anchor + 2];
            float x = matrix[0] * ax + matrix[4] * ay + matrix[8] * az + matrix[12];
            float y = matrix[1] * ax + matrix[5] * ay + matrix[9] * az + matrix[13];
            float z = matrix[2] * ax + matrix[6] * ay + matrix[10] * az + matrix[14];
            float height = Math.max(0, y - ground);
            float softness = options.openingScale(height);
            boolean trunk = panel == NativeSceneState.TRUNK;
            float width = bounds.width() * (trunk ? 0.18f : 0.23f) * softness;
            float depth = bounds.depth() * (trunk ? 0.74f : 0.27f) * softness;
            geometry.place(shadow, NativeSceneGroundShadow.floorX(x, height), ground + 0.001f,
                    NativeSceneGroundShadow.floorZ(z, height), width, depth, -90f,
                    trunk ? 0f : motion.distance * level, 0);
            shadow.material.setParameter("baseColorFactor", 1f, 1f, 1f, opacity);
            geometry.visible(shadow, true);
        }
    }

    int hideOpeningShadows() {
        int visible = 0;
        for (int i = 0; i < openingShadows.length; i++) {
            NativeSceneGeometry.Quad shadow = openingShadows[i];
            if (shadow == null || !shadow.visible) continue;
            visible |= 1 << i;
            geometry.visible(shadow, false);
        }
        return visible;
    }

    void restoreOpeningShadows(int visible) {
        for (int i = 0; i < openingShadows.length; i++) {
            if ((visible & (1 << i)) != 0) geometry.visible(openingShadows[i], true);
        }
    }

    private List<Part> inspect(Map<String, float[]> glassColors, Map<String, JSONObject> glassStyles,
            Map<String, float[]> rearLampColors) {
        Set<Long> interfaces = new HashSet<>();
        Set<Long> caliperMaterials = new HashSet<>();
        List<Part> parts = new ArrayList<>();
        for (int entity : asset.getRenderableEntities()) {
            // The generated rings are controlled separately and remain children of the fixed tyre band.
            String assetName = asset.getName(entity);
            if (NativeTyreVariants.ringIndex(assetName) >= 0) continue;
            int instance = renderables.getInstance(entity);
            String name = assetName == null ? "" : assetName.toLowerCase(Locale.ROOT);
            int count = renderables.getPrimitiveCount(instance);
            List<MaterialInstance> materials = new ArrayList<>(count);
            boolean floor = (name.startsWith("floor") && name.matches("floor(?:[._ ]\\d+)?"))
                    || name.equals("ground") || name.equals("backdrop");
            boolean wheelMaterial = count > 0;
            boolean tireMaterial = false;
            for (int primitive = 0; primitive < count; primitive++) {
                MaterialInstance material = renderables.getMaterialInstanceAt(instance, primitive);
                materials.add(material);
                String label = materialName(material);
                if (label.equals("reverselight")) material.setPolygonOffset(-2f, -4f);
                else if (label.equals("positionlight_rear") || name.equals(gt ? "52_trunk_inner_map_c" : "buildingmesh-00007")) {
                    material.setPolygonOffset(2f, 4f);
                } else if (label.startsWith("glass (rear") || glassColors.containsKey(label)) {
                    material.setPolygonOffset(-1f, -2f);
                }
                floor |= label.equals("floor");
                wheelMaterial &= (label.startsWith("wheel") && label.matches("wheel(?:[. ]\\d+)?"))
                        || label.contains("tripo_material");
                tireMaterial |= label.startsWith("tire ") || label.startsWith("tyre ");
            }
            if (floor || name.equals("21_car_hub_metal_mirror_1")) continue;
            NativeSceneGeometry.Bounds partBounds = getBounds(entity);
            if (!partBounds.valid()) continue;
            Part part = new Part(entity, name, partBounds);
            part.tire = tireMaterial || name.startsWith("tire ") || name.startsWith("tire_");
            if (part.tire) {
                part.tyreRings = NativeTyreVariants.collect(asset, transforms, renderables, entity);
                int base = part.tyreRings.base();
                // Include the pristine ring in both the car and tyre bounds used for pivot placement.
                if (base != 0) partBounds.include(getBounds(base));
            }
            bounds.include(partBounds);
            part.rim = wheelMaterial && !part.tire;
            part.brake = name.startsWith("break_disk") || name.startsWith("brakedisks");
            parts.add(part);
            boolean transparent = !materials.isEmpty();
            for (int primitive = 0; primitive < materials.size(); primitive++) {
                MaterialInstance material = materials.get(primitive);
                if (part.brake && caliperMaterials.add(material.getNativeObject())) brakePaint.add(material);
                String label = materialName(material);
                if (transparent) transparent = label.contains("glass")
                        || glassColors.containsKey(label) || label.startsWith("light turn");
                if ("headlightmain".equals(label) || "headlight high beam".equals(label)) headlights.include(partBounds);
                if (!interfaces.add(material.getNativeObject())) continue;
                float[] film = glassColors.get(label);
                if (film != null) {
                    material.setDepthWrite(false);
                    boolean adjustableReflection = glassStyles.get(label) != null
                            && material.getMaterial().hasParameter(NativeSceneWindowGlass.REFLECTANCE);
                    glass.add(new Glass(material, film, adjustableReflection, null));
                }
                if (gt && gtRunningLights == null && label.equals("positionlight_front")) {
                    try {
                        gtRunningLights = new NativeSceneGtRunningLights(engine, entity, primitive, material);
                        continue;
                    } catch (IOException | RuntimeException exception) {
                        Log.w("ImpulseScene", "Falling back to the original running light material", exception);
                    }
                }
                if (NativeSceneReflectionPaint.isPaint(label)) {
                    paint.add(material);
                    material.setParameter("roughnessFactor", 0.34f);
                    material.setParameter("metallicFactor", 0.62f);
                }
                if (material.getMaterial().hasParameter("emissiveFactor")) {
                    NativeSceneLamp lamp = NativeSceneLamp.bind(material, label, name,
                            partBounds.minZ, partBounds.maxZ, gt, rearLampColors);
                    if (lamp != null) lamps.add(lamp);
                }
            }
            renderables.setCastShadows(instance, !transparent);
            renderables.setReceiveShadows(instance, !transparent);
        }
        if (!bounds.valid()) {
            bounds.include(NativeSceneGeometry.Bounds.of(asset.getBoundingBox(), identity()));
        }
        return parts;
    }

    private int corner(NativeSceneGeometry.Bounds part) {
        int axle = part.x() < bounds.x() ? 0 : 2;
        return axle + (part.z() >= bounds.z() ? 0 : 1);
    }

    // The two files use different units and origins. Keep the original GT centres
    // and ground plane, including when the driver changes the suspension height.
    private boolean inheritWheels(FilamentAsset donor, List<Part> parts) {
        for (Part part : parts) {
            if (part.tire) wheels[corner(part.bounds)].tyre.include(part.bounds);
        }
        NativeSceneGeometry.Bounds[] tyres = new NativeSceneGeometry.Bounds[4];
        for (int i = 0; i < 4; i++) {
            if (!wheels[i].tyre.valid()) return false;
            tyres[i] = new NativeSceneGeometry.Bounds();
        }
        List<Part> incoming = new ArrayList<>();
        List<MaterialInstance> paintTargets = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        int[] components = new int[4];
        try {
            int[] entities = donor.getRenderableEntities();
            // Two bands with five rings each, plus a brake, at every corner.
            if (entities.length != 52) return false;
            for (int entity : entities) {
                String name = donor.getName(entity);
                if (NativeTyreVariants.ringIndex(name) >= 0) continue;
                NativeSceneGeometry.Bounds box = getBounds(entity);
                if (name == null || !box.valid()) return false;
                Part part = new Part(entity, name, box);
                int instance = renderables.getInstance(entity);
                int flag;
                if (name.startsWith("Break_Disks")) {
                    flag = 4;
                    part.brake = true;
                    for (int j = 0; j < renderables.getPrimitiveCount(instance); j++) {
                        MaterialInstance material = renderables.getMaterialInstanceAt(instance, j);
                        if (seen.add(material.getNativeObject())) paintTargets.add(material);
                    }
                } else {
                    flag = name.equals("hub_lb") ? 1 : name.equals("hub_lb_1") ? 2 : 0;
                    if (flag == 0) return false;
                    part.tire = true;
                    part.tyreRings = NativeTyreVariants.collect(donor, transforms, renderables, entity);
                    int base = part.tyreRings.base();
                    if (base == 0 || part.tyreRings.ring(1) == base) return false;
                    box.include(getBounds(base));
                }
                int i = donorCorner(box);
                if ((components[i] & flag) != 0) return false;
                components[i] |= flag;
                if (part.tire) tyres[i].include(box);
                renderables.setCastShadows(instance, true);
                renderables.setReceiveShadows(instance, true);
                incoming.add(part);
            }
            for (int mask : components) if (mask != 7) return false;
            float scale = (wheels[2].tyre.x() + wheels[3].tyre.x() - wheels[0].tyre.x() - wheels[1].tyre.x())
                    / (tyres[2].x() + tyres[3].x() - tyres[0].x() - tyres[1].x());
            // The donor is authored at about 1.06 times the GT scale. Reject an
            // incompatible pair before moving any nodes out of their original tree.
            if (!(scale > 0.90f && scale < 1.00f)) return false;
            for (int i = 0; i < 4; i++) {
                float diameter = tyres[i].height() * scale;
                if (!(Math.abs(diameter - wheels[i].tyre.height()) < 0.005f)) return false;
            }
            for (Part part : incoming) {
                int i = donorCorner(part.bounds);
                NativeSceneGeometry.Bounds from = tyres[i], to = wheels[i].tyre;
                int node = transforms.getInstance(part.entity);
                transforms.getWorldTransform(node, matrix);
                Matrix.setIdentityM(other, 0);
                Matrix.translateM(other, 0, to.x(), to.y(), to.z());
                Matrix.scaleM(other, 0, scale, scale, scale);
                Matrix.translateM(other, 0, -from.x(), -from.y(), -from.z());
                Matrix.multiplyMM(inverse, 0, other, 0, matrix, 0);
                transforms.setParent(node, transforms.getInstance(donor.getRoot()));
                transforms.setTransform(node, inverse);
            }
        } catch (RuntimeException invalid) {
            android.util.Log.w("NativeSceneModel", "Using GT tyres", invalid);
            return false;
        }
        parts.removeIf(part -> part.tire || part.brake);
        for (Part part : incoming) {
            Part mapped = new Part(part.entity, part.name, wheels[donorCorner(part.bounds)].tyre);
            mapped.tire = part.tire;
            mapped.brake = part.brake;
            mapped.tyreRings = part.tyreRings;
            parts.add(mapped);
        }
        brakePaint.clear();
        brakePaint.addAll(paintTargets);
        return true;
    }

    private static int donorCorner(NativeSceneGeometry.Bounds part) {
        return (part.x() < 0 ? 0 : 2) + (part.z() >= 0 ? 0 : 1);
    }

    private void makeWheelPivots(Wheel wheel) {
        wheel.steerPivot = pivot(root, wheel.tyre.x(), wheel.tyre.y(), wheel.tyre.z());
        wheel.rollPivot = pivot(wheel.steerPivot, 0, 0, 0);
        for (int entity : wheel.rolling) reparent(entity, wheel.rollPivot);
        for (int entity : wheel.brakes) {
            reparent(entity, wheel.steerPivot);
            wheel.brakeRest.add(transforms.getTransform(transforms.getInstance(entity), (float[]) null));
        }
    }

    // The Web scene applies both offsets after scaling the body to five units.
    // Door pivots sit just inside the outer skin. Mirrors fold at the inner edge.
    static float doorHingeZ(NativeSceneGeometry.Bounds door, boolean left, float bodyLength) {
        float inset = .01f * (bodyLength / 5f);
        return left ? door.maxZ - inset : door.minZ + inset;
    }

    static float mirrorHingeZ(NativeSceneGeometry.Bounds mirror, boolean left, float bodyLength) {
        float inset = .008f * (bodyLength / 5f);
        return left ? mirror.minZ + inset : mirror.maxZ - inset;
    }

    private void makeOpeningPivots(List<Part> parts) {
        for (int i = 0; i < 4; i++) {
            int door = find("Hinge_" + CORNERS[i]);
            if (door == 0 && gt) {
                int anchor = find(GT_DOORS[i]);
                if (anchor != 0) {
                    NativeSceneGeometry.Bounds box = getBounds(anchor);
                    door = pivot(root, box.minX, box.y(), doorHingeZ(box, i % 2 == 0, bounds.width()));
                    for (Part part : parts) {
                        if (part.name.contains("door") && GT_SIDES[i].matcher(part.name).find()) {
                            reparent(part.entity, door);
                        }
                    }
                }
            }
            doors[i] = motion(door, (float) Math.toDegrees(i % 2 == 0 ? -.7 : .7));
            int pane = find((gt ? GT_WINDOWS : HEV_WINDOWS)[i]);
            if (pane == 0 && i == 1 && !gt) pane = find("Window_FR");
            float drop = pane == 0 ? 0 : getBounds(pane).height() * 0.92f;
            if (door != 0) {
                transforms.getWorldTransform(transforms.getInstance(door), matrix);
                drop /= Math.max(0.00001f, Math.abs(matrix[5]));
            }
            windows[i] = motion(pane, drop);
        }

        int trunk = find("Hinge_TRUNK");
        if (trunk == 0 && gt) {
            NativeSceneGeometry.Bounds box = new NativeSceneGeometry.Bounds();
            List<Integer> lid = new ArrayList<>();
            for (String name : GT_TRUNK) {
                int node = find(name);
                if (node == 0) continue;
                lid.add(node);
                includeSubtreeBounds(node, box);
            }
            if (box.valid()) {
                trunk = pivot(root, box.minX, box.maxY, box.z());
                for (int node : lid) reparent(node, trunk);
            }
        }
        doors[4] = motion(trunk, (float) Math.toDegrees(1.05));
        for (int i = 0; i < 2; i++) {
            List<Integer> nodes = new ArrayList<>();
            NativeSceneGeometry.Bounds box = new NativeSceneGeometry.Bounds();
            for (String name : gt
                    ? new String[] {i == 0 ? "31_LF_door_mirror" : "42_RF_door_mirror"}
                    : HEV_MIRROR[i]) {
                int node = find(name);
                if (node == 0) continue;
                nodes.add(node);
                box.include(getBounds(node));
            }
            if (nodes.isEmpty() || doors[i] == null) continue;
            int hinge = pivotInWorld(doors[i].entity, box.x(), box.y(), mirrorHingeZ(box, i == 0, bounds.width()));
            for (int node : nodes) reparent(node, hinge);
            mirrors[i] = motion(hinge, (float) Math.toDegrees(i == 0 ? 1.15 : -1.15));
        }
    }

    private void includeSubtreeBounds(int entity, NativeSceneGeometry.Bounds bounds) {
        bounds.include(getBounds(entity));
        int node = transforms.getInstance(entity);
        if (node != 0 && transforms.getChildCount(node) != 0) {
            for (int child : transforms.getChildren(node, null)) includeSubtreeBounds(child, bounds);
        }
    }

    private NativeSceneGeometry.Quad plate(String name, boolean front, Texture texture, float[][] frames) {
        int placeholder = find(name);
        if (placeholder == 0) return null;
        NativeSceneGeometry.Bounds box = getBounds(placeholder);
        if (!box.valid() || box.depth() <= 0) return null;
        NativeSceneGeometry.Quad plane = geometry.quad(front ? "Front plate" : "Rear plate", texture, false);
        float[] local = frames == null ? null : frames[front ? 0 : 1];
        if (local != null && local[15] == 1) {
            int node = transforms.getInstance(plane.entity);
            transforms.setParent(node, transforms.getInstance(placeholder));
            transforms.setTransform(node, local);
            return plane;
        }
        // External models may not provide a single mesh for each plate.
        float width = NativePlate.width(box.depth());
        float gap = width * .008f;
        float x = front ? box.minX - gap : box.maxX + gap;
        geometry.place(plane, x, box.y(), box.z(), width, width * 0.325f, 0, front ? -90 : 90, placeholder);
        return plane;
    }

    NativeSceneGeometry.Bounds getBounds(int entity) {
        int drawable = renderables.getInstance(entity);
        int node = transforms.getInstance(entity);
        if (drawable == 0 || node == 0) return new NativeSceneGeometry.Bounds();
        Box box = renderables.getAxisAlignedBoundingBox(drawable, null);
        return NativeSceneGeometry.Bounds.of(box, transforms.getWorldTransform(node, matrix));
    }

    private int find(String name) {
        return asset.getFirstEntityByName(name);
    }

    private String name(int entity) {
        String name = asset.getName(entity);
        return name == null ? "" : name.toLowerCase(Locale.ROOT);
    }

    private static String materialName(MaterialInstance material) {
        String name = material.getName();
        return name == null ? "" : name.toLowerCase(Locale.ROOT);
    }

    private int pivot(int parent, float x, float y, float z) {
        Matrix.setIdentityM(matrix, 0);
        Matrix.translateM(matrix, 0, x, y, z);
        int entity = engine.getEntityManager().create();
        pivotEntities.add(entity);
        transforms.create(entity, transforms.getInstance(parent), matrix);
        return entity;
    }

    private int pivotInWorld(int parent, float x, float y, float z) {
        int pivot = pivot(root, x, y, z);
        reparent(pivot, parent);
        return pivot;
    }

    private void reparent(int entity, int parent) {
        int node = transforms.getInstance(entity);
        int parentTransform = transforms.getInstance(parent);
        transforms.getWorldTransform(node, matrix);
        transforms.getWorldTransform(parentTransform, other);
        if (!Matrix.invertM(inverse, 0, other, 0)) return;
        Matrix.multiplyMM(other, 0, inverse, 0, matrix, 0);
        transforms.setParent(node, parentTransform);
        transforms.setTransform(node, other);
    }

    private Motion motion(int entity, float distance) {
        return entity == 0 ? null : new Motion(entity,
                transforms.getTransform(transforms.getInstance(entity), (float[]) null), distance);
    }

    int[] attachRims(FilamentAsset rimAsset, FilamentInstance[] instances, float inches, NativeRimFit.Result fit) {
        lampMaskRevision++;
        Box box = rimAsset.getBoundingBox();
        float[] center = box.getCenter();
        float[] half = box.getHalfExtent();
        int axis = half[0] <= half[1] && half[0] <= half[2] ? 0 : half[1] < half[2] ? 1 : 2;
        float rimRadius = Math.max(half[(axis + 1) % 3], half[(axis + 2) % 3]);
        List<Integer> visible = new ArrayList<>();
        if (!Float.isFinite(rimRadius) || rimRadius <= 0) {
            tyreVariants.select(Float.NaN);
            return ints(visible);
        }
        for (int i = 0; i < wheels.length; i++) {
            Wheel wheel = wheels[i];
            if (wheel.rollPivot == 0 || instances[i] == null) continue;
            int entity = instances[i].getRoot();
            int node = transforms.getInstance(entity);
            transforms.setParent(node, transforms.getInstance(wheel.rollPivot));
            boolean left = i % 2 == 0;
            if (fit != null) {
                wheel.rimRadius = fit.rimRadius;
                wheel.rimFace = (fit.rimFace + NativeRimFit.BLUR_CLEARANCE_METERS * unitsPerMeter)
                        * (left ? 1f : -1f);
                transforms.setTransform(node, left ? fit.left : fit.right);
            } else {
                // Keep renderable documents usable if no reliable profile is available.
                Matrix.setIdentityM(matrix, 0);
                float tireHalfWidth = wheel.tyre.depth() / 2;
                float tireRadius = wheel.tyre.height() / 2;
                float scale = Math.min(0.94f * tireRadius, inches * 0.0132f * unitsPerMeter) / rimRadius;
                float outward = Math.max(0f, tireHalfWidth - half[axis] * scale - 0.016f * unitsPerMeter);
                wheel.rimRadius = rimRadius * scale;
                wheel.rimFace = (outward + half[axis] * scale + 0.003f * unitsPerMeter) * (left ? 1f : -1f);
                Matrix.translateM(matrix, 0, 0, 0, left ? outward : -outward);
                if (!left) Matrix.rotateM(matrix, 0, 180f, 0, 1, 0);
                if (axis == 0) Matrix.rotateM(matrix, 0, -90f, 0, 1, 0);
                if (axis == 1) Matrix.rotateM(matrix, 0, 90f, 1, 0, 0);
                Matrix.scaleM(matrix, 0, scale, scale, scale);
                Matrix.translateM(matrix, 0, -center[0], -center[1], -center[2]);
                transforms.setTransform(node, matrix);
            }
            placeBlur(wheel);
            List<Integer> rimParts = new ArrayList<>();
            for (int drawable : instances[i].getEntities()) {
                int renderable = renderables.getInstance(drawable);
                if (renderable == 0) continue;
                renderables.setCastShadows(renderable, true);
                renderables.setReceiveShadows(renderable, false);
                visible.add(drawable);
                rimParts.add(drawable);
            }
            wheel.rimEntities = ints(rimParts);
        }
        tyreVariants.select(fit == null || visible.isEmpty() ? Float.NaN : inches);
        return ints(visible);
    }

    int tyreMorphCount() { return tyreVariants.activeRings().length; }

    void setTyreMorphForCheck(float inches) {
        if (tyreVariants.select(inches)) lampMaskRevision++;
    }

    void hideIntrinsicRims(boolean hidden) {
        lampMaskRevision++;
        if (hidden) scene.removeEntities(intrinsic);
        else {
            tyreVariants.select(Float.NaN);
            scene.addEntities(intrinsic);
        }
    }

    void blurWheels(float amount, float shutterMix, float shutterArc) {
        if (wheelBlur == null) return;
        boolean visible = amount > 0.002f;
        boolean blendChanged = appliedBlur != amount || appliedShutterMix != shutterMix
                || shutterMix > 0f && appliedShutterArc != shutterArc;
        boolean rotatedLight = visible && rimLight != null && appliedLightRoll != appliedRoll;
        if (!blendChanged && !rotatedLight) return;
        appliedBlur = amount;
        appliedShutterMix = shutterMix;
        appliedShutterArc = shutterArc;
        appliedLightRoll = appliedRoll;
        boolean hideSpokes = blurHidesSpokes ? amount >= 0.75f : amount >= 0.98f;
        boolean hideBrakes = NativeSceneWheelBlur.hideHub(hideSpokes, shutterMix);
        float angle = rimLight == null ? 0f : appliedRoll - blurRestRoll;
        float lightCos = (float) Math.cos(angle);
        float lightSin = (float) Math.sin(angle);
        for (Wheel wheel : wheels) {
            boolean create = visible && wheel.rimRadius > 0 && wheel.blur == null;
            if (create) {
                wheel.blur = wheelBlur.sprite(sharpRim, bakedRim, rimLight);
                placeBlur(wheel);
            }
            if (wheel.blur == null) continue;
            if (visible && (create || blendChanged)) {
                wheel.blur.material.setParameter("shutter", amount, shutterMix, shutterArc);
            }
            if (visible && (create || rotatedLight || hideBrakes != blurHidesBrakes)) {
                wheel.blur.material.setParameter("lightFrame", lightCos, lightSin * wheel.blurLightHandedness,
                        rimBaseGain, hideBrakes && !wheel.brakes.isEmpty() ? 1f : 0f);
            }
            geometry.visible(wheel.blur, visible);
        }
        setBlurSpokesHidden(hideSpokes);
        setBlurBrakesHidden(hideBrakes);
    }

    private void placeBlur(Wheel wheel) {
        if (wheel.blur == null) return;
        int node = transforms.getInstance(wheel.blur.entity);
        if (transforms.getParent(node) != wheel.rollPivot) {
            transforms.setParent(node, transforms.getInstance(wheel.rollPivot));
        }
        Matrix.setIdentityM(other, 0);
        Matrix.translateM(other, 0, 0, 0, wheel.rimFace);
        Matrix.rotateM(other, 0, -(float) Math.toDegrees(blurRestRoll), 0, 0, 1);
        if (wheel.rimFace < 0) Matrix.rotateM(other, 0, 180f, 0, 1, 0);
        wheel.blurLightHandedness = NativeSceneWheelBlur.lightHandedness(other[10]);
        float diameter = wheel.rimRadius * 2 * NativeSceneWheelBlur.MARGIN;
        Matrix.scaleM(other, 0, diameter, diameter, 1);
        transforms.setTransform(node, other);
    }

    NativeSceneWheelBlur.Target wheelBlurTarget() {
        for (int i = 0; i < wheels.length; i++) {
            Wheel wheel = wheels[i];
            if (wheel.steerPivot == 0 || wheel.rimEntities.length == 0 || !(wheel.rimRadius > 0)) continue;
            transforms.getWorldTransform(transforms.getInstance(wheel.steerPivot), matrix);
            float sign = i % 2 == 0 ? 1f : -1f;
            return new NativeSceneWheelBlur.Target(wheel.rimEntities, wheel.rimRadius, matrix[12], matrix[13],
                    matrix[14], matrix[8] * sign, matrix[9] * sign, matrix[10] * sign);
        }
        return null;
    }

    void setWheelBlur(NativeSceneWheelBlur effect, Texture sharp, Texture baked, Texture light,
            float baseGain, float capturedRoll) {
        clearWheelBlur();
        wheelBlur = effect;
        sharpRim = sharp;
        bakedRim = baked;
        rimLight = light;
        rimBaseGain = light == null ? 0f : baseGain;
        blurRestRoll = capturedRoll;
    }

    void clearWheelBlur() {
        setBlurSpokesHidden(false);
        setBlurBrakesHidden(false);
        releaseWheelBlur();
    }

    private void setBlurSpokesHidden(boolean hidden) {
        if (blurHidesSpokes == hidden) return;
        blurHidesSpokes = hidden;
        lampMaskRevision++;
        for (Wheel wheel : wheels) {
            if (wheel.rimEntities.length == 0 || wheel.blur == null) continue;
            if (hidden) scene.removeEntities(wheel.rimEntities);
            else scene.addEntities(wheel.rimEntities);
        }
    }

    private void setBlurBrakesHidden(boolean hidden) {
        if (blurHidesBrakes == hidden) return;
        blurHidesBrakes = hidden;
        lampMaskRevision++;
        for (Wheel wheel : wheels) {
            if (wheel.blur == null) continue;
            for (int entity : wheel.brakes) {
                if (hidden) scene.removeEntity(entity);
                else scene.addEntity(entity);
            }
        }
    }

    private void releaseWheelBlur() {
        for (Wheel wheel : wheels) {
            geometry.destroy(wheel.blur);
            wheel.blur = null;
        }
        if (sharpRim != null) engine.destroyTexture(sharpRim);
        if (bakedRim != null) engine.destroyTexture(bakedRim);
        if (rimLight != null) engine.destroyTexture(rimLight);
        sharpRim = null;
        bakedRim = null;
        rimLight = null;
        wheelBlur = null;
        appliedBlur = -1f;
    }

    void powerBand(NativeSceneGeometry.Quad band, int corner, int flow, float turns, boolean hybrid) {
        Wheel wheel = wheels[corner];
        if (band == null) return;
        boolean enabled = flow != 0 && wheel.steerPivot != 0;
        geometry.visible(band, enabled);
        if (!enabled) return;
        // The renderer owns one band per corner. A body change creates new Wheels.
        // Cache only the association, never a Filament component instance.
        if (wheel.attachedBand != band) {
            int node = transforms.getInstance(band.entity);
            if (transforms.getParent(node) != wheel.steerPivot) {
                transforms.setParent(node, transforms.getInstance(wheel.steerPivot));
                float radius = wheel.tyre.height() * .5f + .022f * unitsPerMeter;
                Matrix.setIdentityM(matrix, 0);
                Matrix.scaleM(matrix, 0, radius, radius, wheel.tyre.depth());
                transforms.setTransform(node, matrix);
            }
            wheel.attachedBand = band;
        }
        band.material.setParameter("motion", flow < 0 ? -1f : 1f,
                NativeScenePowerMotion.xrayTirePhase(turns), hybrid ? 1f : 0f);
    }

    void ghost(boolean active, boolean borrowBody, MaterialProvider provider, Material fresnel) {
        if (appliedGhost == active && (fallback != null) == borrowBody) return;
        if (fallback != null) {
            fallback.release();
            fallback = null;
        }
        if (borrowBody) {
            NativeGhostFallback next = new NativeGhostFallback(engine, provider, fresnel);
            next.apply(chassis);
            fallback = next;
        }
        appliedGhost = active;
        lampMaskRevision++;
        if (active && !borrowBody) scene.removeEntities(chassis);
        else scene.addEntities(chassis);
        if (fog != null) fog.update(Math.max(0, appliedLights), active);
        geometry.visible(curtainFrame, !active);
        setPlateVisible(hasPlate);
    }

    void setPlateVisible(boolean visible) {
        if (hasPlate != visible) lampMaskRevision++;
        hasPlate = visible;
        geometry.visible(frontPlate, visible && !appliedGhost);
        geometry.visible(rearPlate, visible && !appliedGhost);
    }

    void paint(int color) {
        if (color == NativeAppearance.ORIGINAL_MATERIAL) {
            for (MaterialInstance material : paint)
                NativeSceneReflectionPaint.restoreColor(material,reflectionStyles.get(materialName(material)));
            for (MaterialInstance material : flowInstances)
                NativeSceneReflectionPaint.restoreColor(material,reflectionStyles.get(materialName(material)));
            return;
        }
        for (MaterialInstance material : paint) {
            applyPaintColor(material, color);
        }
        for (MaterialInstance material : flowInstances) {
            applyPaintColor(material, color);
        }
    }

    private static void applyPaintColor(MaterialInstance material, int color) {
        material.setParameter("baseColorFactor", NativeAppearance.paintComponent(color, 16),
                NativeAppearance.paintComponent(color, 8), NativeAppearance.paintComponent(color, 0), 1f);
    }

    void installReflectionPaint(NativeSceneReflectionPaint provider, Integer color, float metallic,
            float roughness, float phase) throws IOException {
        if (reflectionStyles.isEmpty() || !flowBindings.isEmpty()) return;
        if (fallback != null) fallback.restore();
        try {
            Map<Long, MaterialInstance> replacements = new HashMap<>();
            for (int entity : chassis) {
                int instance = renderables.getInstance(entity);
                for (int primitive = 0; primitive < renderables.getPrimitiveCount(instance); primitive++) {
                    MaterialInstance original = renderables.getMaterialInstanceAt(instance, primitive);
                    JSONObject style = reflectionStyles.get(materialName(original));
                    if (style == null) continue;
                    long id = original.getNativeObject();
                    MaterialInstance effect = replacements.get(id);
                    if (effect == null) {
                        effect = provider.create(style);
                        flowInstances.add(effect);
                        effect.setDoubleSided(original.isDoubleSided());
                        effect.setCullingMode(original.getCullingMode());
                        if (color != null && color != NativeAppearance.ORIGINAL_MATERIAL) applyPaintColor(effect, color);
                        effect.setParameter("metallicFactor", metallic);
                        effect.setParameter("roughnessFactor", roughness);
                        effect.setParameter(NativeSceneReflectionPaint.PHASE, phase);
                        replacements.put(id, effect);
                    }
                    flowBindings.add(new MaterialBinding(entity, primitive, original));
                    renderables.setMaterialInstanceAt(instance, primitive, effect);
                }
            }
            if (!flowBindings.isEmpty()) lampMaskRevision++;
        } finally {
            if (fallback != null) fallback.apply(chassis);
        }
    }

    void setReflectionPhase(float phase) {
        for (MaterialInstance material : flowInstances) material.setParameter(NativeSceneReflectionPaint.PHASE, phase);
    }

    void restoreReflectionPaint() {
        if (fallback != null) fallback.restore();
        try {
            if (!flowBindings.isEmpty()) lampMaskRevision++;
            for (MaterialBinding binding : flowBindings) {
                binding.set(renderables, binding.original);
            }
            flowBindings.clear();
            for (MaterialInstance material : flowInstances) engine.destroyMaterialInstance(material);
            flowInstances.clear();
        } finally {
            if (fallback != null) fallback.apply(chassis);
        }
    }

    void brakePaint(int color) {
        for (MaterialInstance material : brakePaint) {
            material.setParameter("baseColorFactor", Colors.RgbaType.SRGB, Color.red(color) / 255f,
                    Color.green(color) / 255f, Color.blue(color) / 255f, 1f);
        }
    }

    void wheelDepthOffset(float meters) {
        transforms.openLocalTransformTransaction();
        for (int i = 0; i < wheels.length; i++) {
            Wheel wheel = wheels[i];
            float outward = (i % 2 == 0 ? 1f : -1f) * meters * unitsPerMeter;
            for (int j = 0; j < wheel.brakeRest.size(); j++) {
                System.arraycopy(wheel.brakeRest.get(j), 0, matrix, 0, matrix.length);
                matrix[14] += outward;
                transforms.setTransform(transforms.getInstance(wheel.brakes.get(j)), matrix);
            }
        }
        transforms.commitLocalTransformTransaction();
    }

    void paintFinish(float metallic, float roughness) {
        for (MaterialInstance material : paint) {
            material.setParameter("metallicFactor", metallic);
            material.setParameter("roughnessFactor", roughness);
        }
        for (MaterialInstance material : flowInstances) {
            material.setParameter("metallicFactor", metallic);
            material.setParameter("roughnessFactor", roughness);
        }
    }

    private void bindWindshieldGlass() {
        int entity = find(gt ? "07_car_body_glass" : "Windshield");
        int instance = renderables.getInstance(entity);
        if (instance == 0) return;
        for (int primitive = 0; primitive < renderables.getPrimitiveCount(instance); primitive++) {
            MaterialInstance original = renderables.getMaterialInstanceAt(instance, primitive);
            Glass source = null;
            for (Glass pane : glass) {
                if (pane.material.getNativeObject() == original.getNativeObject()) {
                    source = pane;
                    break;
                }
            }
            if (source == null) continue;
            // The windshield and side panes share a glTF material. Reuse its shader.
            MaterialInstance material = MaterialInstance.duplicate(original, original.getName());
            MaterialBinding binding = new MaterialBinding(entity, primitive, original);
            binding.set(renderables, material);
            glass.add(new Glass(material, source.color, source.adjustableReflection, binding));
        }
    }

    void tint(float percent) {
        float opacity = NativeAppearance.windowOpacity(percent);
        for (Glass entry : glass) {
            float gain = entry.windshieldBinding == null ? NativeSceneWindowGlass.DIFFUSE_GAIN
                    : NativeSceneWindowGlass.WINDSHIELD_DIFFUSE_GAIN;
            float[] rgba = entry.color;
            entry.material.setParameter("baseColorFactor", rgba[0] * gain, rgba[1] * gain, rgba[2] * gain, opacity);
        }
    }

    void windowReflectionGain(float gain) {
        float reflectance = NativeSceneWindowGlass.reflectance(gain);
        for (Glass pane : glass) {
            if (pane.adjustableReflection) {
                pane.material.setParameter(NativeSceneWindowGlass.REFLECTANCE, reflectance);
            }
        }
    }

    void setFogAssets(AssetManager assets) {
        fogAssets = assets;
        if (!fogSettings.isEmpty()) setFogAssignments(fogSettings);
    }

    void setFogAssignments(String json) {
        String next = json == null ? "" : json;
        if (!next.equals(fogSettings)) lampMaskRevision++;
        fogSettings = next;
        if (fog == null && !fogSettings.isEmpty()) ensureFog();
        if (fog == null) return;
        if (fallback != null) fallback.restore();
        try {
            fog.settings(fogSettings);
            refreshFogLights();
        } finally {
            if (fallback != null) fallback.apply(chassis);
        }
    }

    String assignFog(String group, int entity, float[] worldPoint, String currentJson) {
        if (appliedGhost) return null;
        ensureFog();
        if (fog == null) return null;
        String updated = fog.assign(group, entity, worldPoint, currentJson, unitsPerMeter, bounds.x());
        if (updated != null) {
            fogSettings = updated;
            lampMaskRevision++;
            refreshFogLights();
        }
        return updated;
    }

    private void ensureFog() {
        if (fog == null && fogAssets != null) {
            if (fallback != null) fallback.restore();
            try {
                fog = new NativeSceneFog(engine, scene, geometry, asset, fogAssets, gt);
                fog.settings(fogSettings);
                lampMaskRevision++;
            } finally {
                if (fallback != null) fallback.apply(chassis);
            }
        }
    }

    int lampMaskRevision() { return lampMaskRevision; }

    // Only geometry belonging to the displayed car counts as a body tap.
    // Ground shadows, wheel blur, powertrain and camera overlays are separate renderables.
    boolean containsBodyPart(int entity) {
        if (entity == 0) return false;
        if (hasPart(chassis, entity) || hasPart(rolling, entity) || hasPart(intrinsic, entity)
                || hasPart(tyreVariants.activeRings(), entity)) return true;
        for (Wheel wheel : wheels) if (hasPart(wheel.rimEntities, entity)) return true;
        return shade != null && shade.entity == entity || curtainFrame != null && curtainFrame.entity == entity
                || frontPlate != null && frontPlate.entity == entity || rearPlate != null && rearPlate.entity == entity;
    }

    private static boolean hasPart(int[] parts, int wanted) {
        for (int entity : parts) if (entity == wanted) return true;
        return false;
    }

    /** A snapshot is needed only after scene membership or a bound material changes. */
    int[] lampMaskCandidates() {
        List<Integer> entities = new ArrayList<>();
        addVisibleMaskEntities(entities, chassis);
        addVisibleMaskEntities(entities, rolling);
        addVisibleMaskEntities(entities, tyreVariants.activeRings());
        addVisibleMaskEntities(entities, intrinsic);
        for (Wheel wheel : wheels) addVisibleMaskEntities(entities, wheel.rimEntities);
        if (fog != null) fog.addMaskEntities(entities);
        if (shade != null && shade.visible) entities.add(shade.entity);
        if (curtainFrame != null && curtainFrame.visible) entities.add(curtainFrame.entity);
        if (frontPlate != null && frontPlate.visible) entities.add(frontPlate.entity);
        if (rearPlate != null && rearPlate.visible) entities.add(rearPlate.entity);
        return ints(entities);
    }

    private void addVisibleMaskEntities(List<Integer> visible, int[] candidates) {
        for (int entity : candidates) {
            if (scene.hasEntity(entity)) visible.add(entity);
        }
    }

    int lampMaskGroup(int entity, int primitive, MaterialInstance material) {
        if (gtRunningLights != null && gtRunningLights.covers(entity,primitive)) return NativeSceneState.POSITION;
        int group = lampMaskGroups.getOrDefault(material.getNativeObject(), 0);
        return fog == null ? group : fog.maskGroup(entity, primitive, group);
    }

    private void refreshFogLights() {
        int lights = Math.max(0, appliedLights);
        int blinking = Math.max(0, appliedBlinking);
        appliedLights = -1;
        lights(lights, blinking);
    }

    void lights(int flags, int blinking) {
        if (appliedLights == flags && appliedBlinking == blinking) return;
        if (fog != null && ((flags ^ appliedLights) & NativeSceneState.FOG_REAR) != 0) lampMaskRevision++;
        appliedLights = flags;
        appliedBlinking = blinking;
        if (gtRunningLights != null) gtRunningLights.update(flags, blinking);
        if ((flags & (NativeSceneState.LOW | NativeSceneState.HIGH | NativeSceneState.FOG_FRONT | NativeSceneState.FOG_REAR)) != 0) {
            ensureFog();
        }
        int fogOverrides = fog == null ? 0 : fog.overrideMask();
        for (NativeSceneLamp lamp : lamps) lamp.update(flags, blinking, fogOverrides);
        if (fog != null) fog.update(flags, appliedGhost);
    }

    void pose(NativeSceneState state, float rideMm) {
        float ride = rideMm * unitsPerMeter / 1000f;
        boolean heightChanged = appliedHeight != ride;
        boolean steerChanged = appliedSteer != state.steer;
        boolean rollChanged = appliedRoll != state.wheelRoll;
        if (heightChanged || steerChanged || rollChanged) {
            transforms.openLocalTransformTransaction();
            if (heightChanged) {
                Matrix.setIdentityM(matrix, 0);
                Matrix.translateM(matrix, 0, 0, ride, 0);
                transforms.setTransform(transforms.getInstance(root), matrix);
                appliedShade = Float.NaN;
            }
            if (rollChanged) Matrix.setRotateM(other, 0, (float) Math.toDegrees(state.wheelRoll), 0, 0, 1);
            for (int i = 0; i < wheels.length; i++) {
                Wheel wheel = wheels[i];
                if (wheel.steerPivot == 0) continue;
                if (heightChanged || (steerChanged && i < 2)) {
                    Matrix.setIdentityM(matrix, 0);
                    Matrix.translateM(matrix, 0, wheel.tyre.x(), wheel.tyre.y() - ride, wheel.tyre.z());
                    if (i < 2) Matrix.rotateM(matrix, 0, state.steer, 0, 1, 0);
                    transforms.setTransform(transforms.getInstance(wheel.steerPivot), matrix);
                }
                if (rollChanged) transforms.setTransform(transforms.getInstance(wheel.rollPivot), other);
            }
            transforms.commitLocalTransformTransaction();
            appliedHeight = ride;
            appliedSteer = state.steer;
            appliedRoll = state.wheelRoll;
        }
        for (int i = 0; i < doors.length; i++) rotate(doors[i], state.opening[i], i == 4 ? 0 : 1, i == 4 ? 1 : 0);
        for (int i = 0; i < windows.length; i++) translateWindow(windows[i], state.opening[NativeSceneState.WINDOWS + i]);
        for (Motion mirror : mirrors) rotate(mirror, state.opening[NativeSceneState.MIRRORS], 1, 0);
        applyRoof(state.opening[NativeSceneState.ROOF], state.opening[NativeSceneState.SHADE], ride);
    }

    private void rotate(Motion motion, float level, float y, float z) {
        if (motion == null || motion.applied == level) return;
        motion.applied = level;
        System.arraycopy(motion.rest, 0, matrix, 0, matrix.length);
        Matrix.rotateM(matrix, 0, motion.distance * level, 0, y, z);
        transforms.setTransform(transforms.getInstance(motion.entity), matrix);
    }

    private void translateWindow(Motion motion, float level) {
        if (motion == null || motion.applied == level) return;
        motion.applied = level;
        System.arraycopy(motion.rest, 0, matrix, 0, matrix.length);
        matrix[13] -= level * motion.distance;
        transforms.setTransform(transforms.getInstance(motion.entity), matrix);
    }

    private void applyRoof(float level, float shadeLevel, float ride) {
        if (roof != null && roof.applied != level) {
            roof.applied = level;
            System.arraycopy(roof.rest, 0, matrix, 0, matrix.length);
            NativeSceneRoofMotion.apply(gt, level, roof.distance, matrix);
            transforms.setTransform(transforms.getInstance(roof.entity), matrix);
        }
        if (shade != null && appliedShade != shadeLevel) {
            appliedShade = shadeLevel;
            float closedWidth = roofBounds.width() * NativeAppearance.CURTAIN_SCALE;
            shadeWidth = NativeSceneRoofMotion.curtainWidth(closedWidth,shadeLevel);
            if (shadeWidth > 0) {
                geometry.place(shade, roofBounds.x() + (closedWidth - shadeWidth) / 2,
                        roofBounds.minY - NativeAppearance.CURTAIN_LOWERING + ride,
                        roofBounds.z(), shadeWidth,
                        roofBounds.depth() * NativeAppearance.CURTAIN_SCALE, -90, 0, root);
            }
        }
        boolean visible = shadeWidth > 0 && !appliedGhost;
        if (shade != null && shade.visible != visible) lampMaskRevision++;
        geometry.visible(shade, visible);
    }

    void detach() {
        if (fallback != null) {
            fallback.release();
            fallback = null;
        }
        restoreReflectionPaint();
        for (Glass pane : glass) {
            if (pane.windshieldBinding == null) continue;
            pane.windshieldBinding.set(renderables, pane.windshieldBinding.original);
            engine.destroyMaterialInstance(pane.material);
        }
        if (fog != null) fog.release();
        if (gtRunningLights != null) gtRunningLights.release(engine);
        for (NativeSceneGeometry.Quad shadow : openingShadows) geometry.destroy(shadow);
        if (openingShadowTexture != null) engine.destroyTexture(openingShadowTexture);
        geometry.destroy(frontPlate);
        geometry.destroy(rearPlate);
        geometry.destroy(curtainFrame);
        geometry.destroy(shade);
        releaseWheelBlur();
        scene.removeEntities(chassis);
        scene.removeEntities(rolling);
        tyreVariants.detach();
        scene.removeEntities(intrinsic);
        for (int i = pivotEntities.size() - 1; i >= 0; i--) {
            int entity = pivotEntities.get(i);
            engine.destroyEntity(entity);
            engine.getEntityManager().destroy(entity);
        }
    }

    private static float[] identity() {
        float[] result = new float[16];
        Matrix.setIdentityM(result, 0);
        return result;
    }

    static int[] ints(List<Integer> values) {
        int[] result = new int[values.size()];
        for (int i = 0; i < result.length; i++) result[i] = values.get(i);
        return result;
    }
}
