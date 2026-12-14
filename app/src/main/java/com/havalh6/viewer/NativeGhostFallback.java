package com.havalh6.viewer;

import com.google.android.filament.Engine;
import com.google.android.filament.Material;
import com.google.android.filament.MaterialInstance;
import com.google.android.filament.RenderableManager;
import com.google.android.filament.VertexBuffer;
import com.google.android.filament.gltfio.MaterialProvider;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;

/** Used only when the merged X-ray shell failed to load. Borrows the existing body geometry. */
final class NativeGhostFallback {
    private final Engine engine;
    private final RenderableManager manager;
    private final MaterialProvider provider;
    private final Material fresnel;
    private boolean instanceFailed;
    private final EnumMap<Material.CullingMode, MaterialInstance> skins = new EnumMap<>(Material.CullingMode.class);
    private final EnumMap<Material.CullingMode, MaterialInstance> flat = new EnumMap<>(Material.CullingMode.class);
    private final List<Part> parts = new ArrayList<>();

    private static final class Part {
        final int entity;
        final boolean casts;
        final MaterialInstance[] originals;

        Part(int entity, boolean casts, int count) {
            this.entity = entity;
            this.casts = casts;
            originals = new MaterialInstance[count];
        }
    }

    NativeGhostFallback(Engine engine, MaterialProvider provider, Material fresnel) {
        this.engine = engine;
        manager = engine.getRenderableManager();
        this.provider = provider;
        this.fresnel = fresnel;
    }

    private MaterialInstance skin(int instance, int primitive, Material.CullingMode side) {
        boolean lit = fresnel != null && manager.getEnabledAttributesAt(instance, primitive)
                .contains(VertexBuffer.VertexAttribute.TANGENTS);
        EnumMap<Material.CullingMode, MaterialInstance> cache = lit ? skins : flat;
        MaterialInstance skin = cache.get(side);
        if (skin != null) return skin;
        if (lit && !instanceFailed) {
            try {
                skin = fresnel.createInstance();
            } catch (IllegalStateException unavailable) {
                // Keep successful instances. Retry the shader on the next activation.
                instanceFailed = true;
            }
        }
        if (skin == null) {
            cache = flat;
            skin = flat.get(side);
            if (skin != null) return skin;
            // Same face-on opacity as NativeSceneAssets.prepareGhost.
            MaterialProvider.MaterialKey key = new MaterialProvider.MaterialKey();
            key.unlit = true;
            key.alphaMode = 2;
            skin = provider.createMaterialInstance(key, new int[8], "X-ray fallback", "");
        }
        if (skin == null) throw new IllegalStateException("Cannot create the X-ray shell");
        cache.put(side, skin);
        if (cache == flat) skin.setParameter("baseColorFactor", 1f, 1f, 1f, .024f);
        skin.setDepthWrite(false);
        skin.setCullingMode(side);
        return skin;
    }

    void apply(int[] chassis) {
        if (!parts.isEmpty()) throw new IllegalStateException("X-ray shell already bound");
        try {
            for (int entity : chassis) {
                int instance = manager.getInstance(entity);
                if (instance == 0) continue;
                int count = manager.getPrimitiveCount(instance);
                if (count == 0) continue;
                Part part = new Part(entity, manager.isShadowCaster(instance), count);
                parts.add(part);
                manager.setCastShadows(instance, false);
                for (int i = 0; i < count; i++) {
                    MaterialInstance original = manager.getMaterialInstanceAt(instance, i);
                    part.originals[i] = original;
                    manager.setMaterialInstanceAt(instance, i, skin(instance, i, original.getCullingMode()));
                }
            }
            if (parts.isEmpty()) throw new IllegalStateException("Empty X-ray chassis");
        } catch (RuntimeException failure) {
            release();
            throw failure;
        }
    }

    void restore() {
        for (Part part : parts) {
            int instance = manager.getInstance(part.entity);
            if (instance == 0) continue;
            for (int i = 0; i < part.originals.length; i++) {
                if (part.originals[i] != null) manager.setMaterialInstanceAt(instance, i, part.originals[i]);
            }
            manager.setCastShadows(instance, part.casts);
        }
        parts.clear();
    }

    void release() {
        restore();
        for (MaterialInstance skin : skins.values()) engine.destroyMaterialInstance(skin);
        for (MaterialInstance skin : flat.values()) engine.destroyMaterialInstance(skin);
        skins.clear();
        flat.clear();
    }
}
