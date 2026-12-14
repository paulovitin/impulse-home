package com.havalh6.viewer;

import android.content.res.AssetManager;
import android.util.Log;

import com.google.android.filament.Box;
import com.google.android.filament.Engine;
import com.google.android.filament.IndexBuffer;
import com.google.android.filament.MaterialInstance;
import com.google.android.filament.RenderableManager;
import com.google.android.filament.Scene;
import com.google.android.filament.TransformManager;
import com.google.android.filament.VertexBuffer;
import com.google.android.filament.gltfio.FilamentAsset;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static com.havalh6.viewer.NativeSceneFogSelection.FRONT;
import static com.havalh6.viewer.NativeSceneFogSelection.REAR;
import static com.havalh6.viewer.NativeSceneState.FOG_FRONT;
import static com.havalh6.viewer.NativeSceneState.FOG_REAR;

/** Render-thread bindings. Front emitters own their material and rear overlays own only one island. */
final class NativeSceneFog {
    private final Engine engine;
    private final Scene scene;
    private final RenderableManager renderables;
    private final TransformManager transforms;
    private final NativeSceneGeometry geometry;
    private final boolean gt;
    private final int[] modelEntities;
    private final List<Binding> bindings = new ArrayList<>();
    private final List<Assigned> front = new ArrayList<>();
    private final List<Assigned> rear = new ArrayList<>();
    private boolean customFront;
    private boolean customRear;
    private boolean hidden;
    private String settings;
    private int flags;

    private static final class Binding {
        final NativeSceneFogSelection.Surface surface;
        final int entity;

        Binding(NativeSceneFogSelection.Surface surface, int entity) {
            this.surface = surface;
            this.entity = entity;
        }
    }

    private static final class Assigned {
        final String id;
        final Binding binding;
        final MaterialInstance original;
        final MaterialInstance lamp;
        final int entity;
        final VertexBuffer vertices;
        final IndexBuffer indices;
        boolean visible;

        Assigned(String id, Binding binding, MaterialInstance original, MaterialInstance lamp, int entity,
                VertexBuffer vertices, IndexBuffer indices) {
            this.id = id;
            this.binding = binding;
            this.original = original;
            this.lamp = lamp;
            this.entity = entity;
            this.vertices = vertices;
            this.indices = indices;
        }
    }

    NativeSceneFog(Engine engine, Scene scene, NativeSceneGeometry geometry, FilamentAsset asset,
            AssetManager assets, boolean gt) {
        this.engine = engine;
        this.scene = scene;
        this.geometry = geometry;
        this.gt = gt;
        modelEntities = asset.getRenderableEntities();
        renderables = engine.getRenderableManager();
        transforms = engine.getTransformManager();
        String model = gt ? "gt" : "hev";
        try (InputStream stream = assets.open("scene-fog/scene-fog-" + model + ".bin")) {
            for (NativeSceneFogSelection.Surface surface : NativeSceneFogSelection.read(stream)) {
                int entity = asset.getFirstEntityByName(surface.entity);
                if (entity == 0) continue;
                int instance = renderables.getInstance(entity);
                if (instance == 0 || surface.primitive >= renderables.getPrimitiveCount(instance)) continue;
                MaterialInstance material = renderables.getMaterialInstanceAt(instance, surface.primitive);
                if (material.getMaterial().hasParameter("emissiveFactor")) bindings.add(new Binding(surface, entity));
            }
        } catch (FileNotFoundException ignored) {
            // An APK built without vehicle assets has no fog table.
        } catch (IOException | RuntimeException error) {
            Log.w("ImpulseScene", "Could not bind fog geometry", error);
        }
    }

    void settings(String json) {
        String next = json == null ? "" : json;
        if (next.equals(settings)) return;
        settings = next;
        customFront = applyGroup(front, FRONT, resolve(next, FRONT));
        customRear = applyGroup(rear, REAR, resolve(next, REAR));
        update(flags, hidden);
    }

    String assign(String group, int entity, float[] point, String json, float unitsPerMeter, float centerX) {
        if ((!FRONT.equals(group) && !REAR.equals(group)) || point == null || point.length < 3 || entity == 0) return null;
        int source = entity;
        for (Assigned light : rear) if (light.entity == entity) source = light.binding.entity;
        boolean belongsToCar = false;
        for (int candidate : modelEntities) {
            if (source == candidate) {
                belongsToCar = true;
                break;
            }
        }
        if (!belongsToCar) return null;
        boolean useRay = point.length >= 6;
        float radius = .15f * unitsPerMeter;
        float[] score = {useRay ? Float.POSITIVE_INFINITY : radius * radius};
        float[] world = new float[16];
        Binding nearest = null;
        int face = -1;
        for (Binding binding : bindings) {
            if (!group.equals(binding.surface.group) || binding.entity != source) continue;
            transforms.getWorldTransform(transforms.getInstance(binding.entity), world);
            int hit = useRay ? binding.surface.rayFace(world, point, score)
                    : binding.surface.nearestFace(world, point, score);
            if (hit >= 0) {
                face = hit;
                nearest = binding;
            }
        }
        // A separate glass façade can win the entity query. Search behind it on
        // this end of the car only, using the ray instead of unreliable Android 9 depth.
        boolean rightEnd = !useRay ? FRONT.equals(group)
                : (FRONT.equals(group) ? point[0] <= centerX : point[0] >= centerX);
        if (nearest == null && rightEnd) {
            for (Binding binding : bindings) {
                if (!group.equals(binding.surface.group)) continue;
                transforms.getWorldTransform(transforms.getInstance(binding.entity), world);
                int hit = useRay ? binding.surface.rayFace(world, point, score)
                        : binding.surface.nearestFace(world, point, score);
                if (hit >= 0) {
                    face = hit;
                    nearest = binding;
                }
            }
        }
        if (nearest == null) return null;
        boolean isFront = FRONT.equals(group);
        List<Assigned> lamps = isFront ? front : rear;
        List<String> previous = installedIds(lamps);
        List<String> ids = isFront ? toggledFront(nearest)
                : Collections.singletonList(nearest.surface.id + "|f" + face);
        if (!applyGroup(lamps, group, ids) && !ids.isEmpty()) {
            applyGroup(lamps, group, previous);
            update(flags, hidden);
            return null;
        }
        // An empty manual front selection remains empty until the model is loaded again.
        if (isFront) customFront = true;
        else customRear = true;
        settings = NativeSceneFogSelection.replace(json, group, ids);
        update(flags, hidden);
        return settings;
    }

    private static List<String> installedIds(List<Assigned> installed) {
        List<String> ids = new ArrayList<>();
        for (Assigned assigned : installed) ids.add(assigned.id);
        return ids;
    }

    private List<String> toggledFront(Binding selected) {
        List<String> ids = new ArrayList<>();
        boolean removed = false;
        for (Assigned current : front) {
            if (current.binding == selected) removed = true;
            else ids.add(current.id);
        }
        if (!removed) ids.add(selected.surface.id);
        return ids;
    }

    private List<String> resolve(String json, String group) {
        List<String> keys = NativeSceneFogSelection.ids(json, group);
        List<String> available = new ArrayList<>();
        for (String key : keys) {
            if (find(group, key) != null) available.add(key);
        }
        if (!available.isEmpty()) return available;
        if (FRONT.equals(group)) {
            return Collections.singletonList(gt
                    ? "13_Headlight_Map_c_f_5|Fog Front" : "BuildingMesh-00026|HeadlightMain");
        }
        if (!gt) return Collections.singletonList("BuildingMesh-00027|Glass (Rear Lights)|f144");
        available.add("13_Headlight_Map_c_b|Reflecting Red|f0");
        available.add("13_Headlight_Map_c_b|Reflecting Red|f3");
        return available;
    }

    private Binding find(String group, String id) {
        for (Binding binding : bindings) {
            if (group.equals(binding.surface.group) && NativeSceneFogSelection.seed(binding.surface, id) >= -1) return binding;
        }
        return null;
    }

    private static boolean hasBinding(List<Assigned> installed, Binding binding) {
        for (Assigned item : installed) if (item.binding == binding) return true;
        return false;
    }

    private boolean applyGroup(List<Assigned> installed, String group, List<String> ids) {
        clear(installed);
        for (String id : ids) {
            Binding binding = find(group, id);
            if (binding == null) continue;
            if (FRONT.equals(group) && hasBinding(installed, binding)) continue;
            int renderable = renderables.getInstance(binding.entity);
            if (renderable == 0) continue;
            MaterialInstance original = renderables.getMaterialInstanceAt(renderable, binding.surface.primitive);
            MaterialInstance lamp = MaterialInstance.duplicate(original, "Fog " + id);
            if (lamp == null) continue;
            if (FRONT.equals(group)) {
                renderables.setMaterialInstanceAt(renderable, binding.surface.primitive, lamp);
                installed.add(new Assigned(id, binding, original, lamp, 0, null, null));
            } else {
                int seed = NativeSceneFogSelection.seed(binding.surface, id);
                int[] index = seed < 0 ? binding.surface.indices : binding.surface.componentIndices(seed);
                boolean duplicate = false;
                for (Assigned existing : installed) {
                    if (existing.binding == binding && java.util.Arrays.equals(index, component(existing))) {
                        duplicate = true;
                        break;
                    }
                }
                if (duplicate) engine.destroyMaterialInstance(lamp);
                else {
                    try {
                        installed.add(createRear(id, binding, original, lamp, index));
                    } catch (RuntimeException error) {
                        engine.destroyMaterialInstance(lamp);
                        Log.w("ImpulseScene", "Could not bind rear fog component", error);
                    }
                }
            }
        }
        return !installed.isEmpty();
    }

    private int[] component(Assigned assigned) {
        int seed = NativeSceneFogSelection.seed(assigned.binding.surface, assigned.id);
        return seed < 0 ? assigned.binding.surface.indices : assigned.binding.surface.componentIndices(seed);
    }

    private Assigned createRear(String id, Binding binding, MaterialInstance original, MaterialInstance lamp, int[] faces) {
        float[] coordinates = binding.surface.vertices;
        float[] normals = binding.surface.normals();
        int count = coordinates.length / NativeSceneFogSelection.STRIDE;
        ByteBuffer vertexData = ByteBuffer.allocateDirect(count * NativeSceneGeometry.VERTEX_STRIDE).order(ByteOrder.nativeOrder());
        NativeSceneGeometry.Bounds bounds = new NativeSceneGeometry.Bounds();
        for (int vertex = 0; vertex < count; vertex++) {
            int offset = vertex * NativeSceneFogSelection.STRIDE;
            vertexData.putFloat(coordinates[offset]).putFloat(coordinates[offset + 1]).putFloat(coordinates[offset + 2]);
            vertexData.putFloat(coordinates[offset + 3]).putFloat(coordinates[offset + 4]);
            vertexData.putFloat(coordinates[offset + 3]).putFloat(coordinates[offset + 4]);
            putTangent(vertexData, normals, vertex * 3);
            vertexData.putFloat(1f).putFloat(1f).putFloat(1f).putFloat(1f);
            bounds.include(coordinates[offset], coordinates[offset + 1], coordinates[offset + 2]);
        }
        vertexData.flip();
        ByteBuffer indexData = ByteBuffer.allocateDirect(faces.length * NativeSceneGeometry.INDEX_BYTES).order(ByteOrder.nativeOrder());
        for (int face : faces) indexData.putShort((short) face);
        indexData.flip();
        VertexBuffer vertices = null;
        IndexBuffer indices = null;
        int entity = 0;
        try {
            vertices = geometry.vertices(count);
            vertices.setBufferAt(engine, 0, vertexData);
            indices = new IndexBuffer.Builder().indexCount(faces.length)
                    .bufferType(IndexBuffer.Builder.IndexType.USHORT).build(engine);
            indices.setBuffer(engine, indexData);
            lamp.setPolygonOffset(-3f, -4f);
            int parent = transforms.getInstance(binding.entity);
            entity = engine.getEntityManager().create();
            transforms.create(entity, parent, IDENTITY);
            Box box = new Box(bounds.x(), bounds.y(), bounds.z(), bounds.width() * .5f, bounds.height() * .5f, bounds.depth() * .5f);
            new RenderableManager.Builder(1).geometry(0, RenderableManager.PrimitiveType.TRIANGLES, vertices, indices)
                    .boundingBox(box).material(0, lamp).castShadows(false).receiveShadows(false).priority(5).build(engine, entity);
            return new Assigned(id, binding, original, lamp, entity, vertices, indices);
        } catch (RuntimeException error) {
            if (entity != 0) {
                engine.destroyEntity(entity);
                engine.getEntityManager().destroy(entity);
            }
            if (indices != null) engine.destroyIndexBuffer(indices);
            if (vertices != null) engine.destroyVertexBuffer(vertices);
            throw error;
        }
    }

    private static void putTangent(ByteBuffer buffer, float[] normal, int index) {
        float x = normal[index], y = normal[index + 1], z = normal[index + 2];
        float length = (float) Math.sqrt(x * x + y * y + z * z);
        if (length == 0f) {
            buffer.putFloat(0f).putFloat(0f).putFloat(0f).putFloat(1f);
            return;
        }
        float w = (float) Math.sqrt(Math.max(0f, .5f + .5f * z / length));
        if (w < .0001f) buffer.putFloat(1f).putFloat(0f).putFloat(0f).putFloat(.0001f);
        else {
            float scale = .5f / (w * length);
            buffer.putFloat(-y * scale).putFloat(x * scale).putFloat(0f).putFloat(w);
        }
    }

    private static final float[] IDENTITY = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};

    int overrideMask() { return (customFront ? FOG_FRONT : 0) | (customRear ? FOG_REAR : 0); }

    void addMaskEntities(List<Integer> entities) {
        for (Assigned item : rear) if (item.visible) entities.add(item.entity);
    }

    int maskGroup(int entity, int primitive, int stockGroup) {
        for (Assigned item : rear) if (item.entity == entity) return FOG_REAR;
        if (customRear) stockGroup &= ~FOG_REAR;
        for (Assigned item : front) {
            Binding binding = item.binding;
            if (binding.entity == entity && binding.surface.primitive == primitive) return FOG_FRONT;
        }
        return customFront ? stockGroup & ~FOG_FRONT : stockGroup;
    }

    void update(int flags, boolean hidden) {
        this.flags = flags;
        this.hidden = hidden;
        boolean frontOn = (flags & FOG_FRONT) != 0;
        for (Assigned item : front) {
            NativeSceneLamp.frontFog(item.lamp, frontOn);
        }
        boolean rearOn = !hidden && (flags & FOG_REAR) != 0;
        for (Assigned item : rear) {
            if (item.visible == rearOn) continue;
            item.visible = rearOn;
            if (rearOn) {
                item.lamp.setParameter("emissiveFactor", 2.8f, .028f, .008f);
                scene.addEntity(item.entity);
            } else scene.removeEntity(item.entity);
        }
    }

    void release() {
        clear(front);
        clear(rear);
    }

    private void clear(List<Assigned> assigned) {
        for (Assigned item : assigned) {
            if (item.entity == 0) {
                int renderable = renderables.getInstance(item.binding.entity);
                if (renderable != 0) renderables.setMaterialInstanceAt(renderable, item.binding.surface.primitive, item.original);
            } else {
                if (item.visible) scene.removeEntity(item.entity);
                engine.destroyEntity(item.entity);
                engine.getEntityManager().destroy(item.entity);
                engine.destroyIndexBuffer(item.indices);
                engine.destroyVertexBuffer(item.vertices);
            }
            engine.destroyMaterialInstance(item.lamp);
        }
        assigned.clear();
    }
}
