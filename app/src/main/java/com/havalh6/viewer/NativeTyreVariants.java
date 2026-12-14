package com.havalh6.viewer;

import com.google.android.filament.RenderableManager;
import com.google.android.filament.Scene;
import com.google.android.filament.TransformManager;
import com.google.android.filament.gltfio.FilamentAsset;

import java.util.Arrays;
import java.util.List;

/** Selects the prebuilt inner ring under each fixed tyre band. */
final class NativeTyreVariants {
    private static final String[] RING_NAMES = {
            "ImpulseTyreBase", "ImpulseTyre19", "ImpulseTyre20", "ImpulseTyre21", "ImpulseTyre22"
    };
    private static final int[] NONE = new int[0];

    static final class Group {
        private final int[] rings = new int[RING_NAMES.length];
        private boolean invalid;

        void add(int index, int entity) {
            if (entity == 0 || rings[index] != 0) invalid = true;
            else rings[index] = entity;
        }

        int base() { return rings[0]; }

        private boolean complete() {
            if (invalid) return false;
            for (int ring : rings) if (ring == 0) return false;
            return true;
        }

        int ring(int preset) { return complete() ? rings[preset] : base(); }
    }

    private final Scene scene;
    private final int[][] presets = new int[RING_NAMES.length][];
    private int[] active = NONE;

    NativeTyreVariants(Scene scene, List<Group> groups) {
        this.scene = scene;
        for (int preset = 0; preset < presets.length; preset++) {
            int[] rings = new int[groups.size()];
            int count = 0;
            for (Group group : groups) {
                int ring = group.ring(preset);
                if (ring != 0) rings[count++] = ring;
            }
            presets[preset] = count == rings.length ? rings : Arrays.copyOf(rings, count);
        }
    }

    static Group collect(FilamentAsset asset, TransformManager transforms, RenderableManager renderables,
            int tyreEntity) {
        Group group = new Group();
        int tyre = transforms.getInstance(tyreEntity);
        if (tyre == 0 || transforms.getChildCount(tyre) == 0) return group;
        for (int child : transforms.getChildren(tyre, null)) {
            int index = ringIndex(asset.getName(child));
            if (index < 0) continue;
            int instance = renderables.getInstance(child);
            group.add(index, instance != 0 ? child : 0);
            if (instance != 0) {
                renderables.setCastShadows(instance, true);
                renderables.setReceiveShadows(instance, true);
            }
        }
        return group;
    }

    static int ringIndex(String name) {
        for (int i = 0; i < RING_NAMES.length; i++) {
            if (RING_NAMES[i].equals(name)) return i;
        }
        return -1;
    }

    static int preset(float inches) {
        return Float.isNaN(inches) ? 0 : Math.min(22, Math.max(19, Math.round(inches))) - 18;
    }

    int[] activeRings() { return active; }

    boolean select(float inches) {
        int[] next = presets[preset(inches)];
        if (Arrays.equals(active, next)) return false;
        if (active.length > 0) scene.removeEntities(active);
        active = next;
        if (active.length > 0) scene.addEntities(active);
        return true;
    }

    void detach() {
        if (active.length > 0) scene.removeEntities(active);
        active = NONE;
    }
}
