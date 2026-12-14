package com.havalh6.viewer;

import com.google.android.filament.Engine;
import com.google.android.filament.Material;
import com.google.android.filament.MaterialInstance;
import com.google.android.filament.RenderableManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Render-thread material overrides for the lamp mask pass. */
final class NativeLampMask {
    static final int LIGHT_FLAGS = NativeSceneState.LOW | NativeSceneState.HIGH
            | NativeSceneState.REVERSE | NativeSceneState.FOG_FRONT;
    private static final int TURNS = NativeSceneState.LEFT | NativeSceneState.RIGHT;
    private static final int RED = NativeSceneState.BRAKE | NativeSceneState.POSITION_REAR | NativeSceneState.FOG_REAR;
    private static final int EMITTERS = LIGHT_FLAGS | RED | TURNS | NativeSceneState.POSITION;
    private static final int BLINK_SHIFT = 12;
    private static final int[] NO_ENTITIES = new int[0];
    private static final Primitive[] NO_PRIMITIVES = new Primitive[0];

    private static final class Primitive {
        final int entity;
        final int primitive;
        final MaterialInstance original;
        final MaterialInstance unlit;
        final int group;
        int activeRenderable;

        Primitive(int entity, int primitive, MaterialInstance original, MaterialInstance unlit, int group) {
            this.entity = entity;
            this.primitive = primitive;
            this.original = original;
            this.unlit = unlit;
            this.group = group;
        }
    }

    private final Engine engine;
    private final RenderableManager renderables;
    private final MaterialInstance black;
    private final MaterialInstance white;
    private MaterialInstance invisible;
    private MaterialInstance red, amber, running;
    private int lastFlags = -1;
    private float lastCenter;
    private NativeSceneModel cachedModel;
    private int cachedRevision = -1;
    private int[] entities = NO_ENTITIES;
    private Primitive[] primitives = NO_PRIMITIVES;
    private int emitterGroups;
    private int applied;
    private boolean hasEmitters;
    private boolean released;

    NativeLampMask(Engine engine, MaterialInstance black, MaterialInstance white) {
        this.engine = engine;
        this.renderables = engine.getRenderableManager();
        this.black = black;
        this.white = white;
    }

    static int sources(int visible, int blinking) {
        int flags = visible & EMITTERS;
        if ((flags & NativeSceneState.POSITION) != 0) {
            // During the dark half of a pulse the same-side DRL stays dark.
            flags |= (blinking & TURNS) << BLINK_SHIFT;
        } else if ((flags & TURNS) != 0) {
            // Include the shared strip for amber only. Neither side is emitting white.
            flags |= NativeSceneState.POSITION | (TURNS << BLINK_SHIFT);
        }
        return flags;
    }

    static float runningLevel(int flags, int side) {
        int tone = NativeSceneGtRunningLights.tone(flags, flags >>> BLINK_SHIFT, side);
        return tone == NativeSceneGtRunningLights.AMBER ? .5f : tone == NativeSceneGtRunningLights.WHITE ? .75f : 0f;
    }

    private MaterialInstance level(float value) {
        MaterialInstance instance = black.getMaterial().createInstance();
        instance.setParameter("level",value);
        return instance;
    }

    // The R8 mask reserves 1 for streaks, .75 for running lights, .5 for
    // amber and .25 for red. No additional render target is needed.
    void configure(int flags, float centerZ) {
        if (lastFlags == flags && lastCenter == centerZ) return;
        if ((flags & RED) != 0 && red == null) red = level(.25f);
        if ((flags & TURNS) != 0 && amber == null) amber = level(.5f);
        if ((flags & NativeSceneState.POSITION) != 0) {
            if (running == null) running = level(-1f);
            running.setParameter("running",runningLevel(flags,NativeSceneState.RIGHT),
                    runningLevel(flags,NativeSceneState.LEFT),centerZ);
        }
        lastFlags = flags;
        lastCenter = centerZ;
    }

    private MaterialInstance emitter(int group) {
        if ((group & LIGHT_FLAGS) != 0) return white;
        if ((group & RED) != 0) return red;
        if ((group & TURNS) != 0) return amber;
        return running;
    }

    void begin(NativeSceneModel model, int flags) {
        if (released || applied != 0) throw new IllegalStateException("Lamp mask pass is unavailable");
        hasEmitters = false;
        int active = flags & EMITTERS;
        if (model == null || active == 0) return;
        int revision = model.lampMaskRevision();
        if (cachedModel != model || cachedRevision != revision) rebuild(model, revision);
        hasEmitters = (emitterGroups & active) != 0;
        if (!hasEmitters) return;
        try {
            while (applied < primitives.length) {
                Primitive slot = primitives[applied++];
                slot.activeRenderable = renderables.getInstance(slot.entity);
                if (slot.activeRenderable == 0) continue;
                MaterialInstance mask = (slot.group & active) != 0 ? emitter(slot.group) : slot.unlit;
                renderables.setMaterialInstanceAt(slot.activeRenderable, slot.primitive, mask);
            }
        } catch (RuntimeException | Error failure) {
            try {
                end();
            } catch (RuntimeException | Error restoreFailure) {
                failure.addSuppressed(restoreFailure);
            }
            hasEmitters = false;
            throw failure;
        }
    }

    boolean hasEmitters() { return hasEmitters; }

    /** Borrowed for scene membership. Its identity stays stable while the set is unchanged. */
    int[] entities() { return hasEmitters ? entities : NO_ENTITIES; }

    /** Call outside the pass if the renderer replaces materials owned by the wheel catalog. */
    void invalidate() {
        if (applied != 0) throw new IllegalStateException("Lamp mask is active");
        cachedRevision = -1;
    }

    void end() {
        Throwable failure = null;
        while (applied > 0) {
            Primitive slot = primitives[--applied];
            int renderable = slot.activeRenderable;
            slot.activeRenderable = 0;
            if (renderable == 0) continue;
            try {
                renderables.setMaterialInstanceAt(renderable, slot.primitive, slot.original);
            } catch (RuntimeException | Error error) {
                if (failure == null) failure = error;
                else failure.addSuppressed(error);
            }
        }
        if (failure instanceof RuntimeException) throw (RuntimeException) failure;
        if (failure instanceof Error) throw (Error) failure;
    }

    void release() {
        if (released) return;
        try {
            end();
        } finally {
            cachedModel = null;
            primitives = NO_PRIMITIVES;
            entities = NO_ENTITIES;
            hasEmitters = false;
            released = true;
            if (red != null) engine.destroyMaterialInstance(red);
            if (amber != null) engine.destroyMaterialInstance(amber);
            if (running != null) engine.destroyMaterialInstance(running);
            if (invisible != null) {
                engine.destroyMaterialInstance(invisible);
                invisible = null;
            }
        }
    }

    private void rebuild(NativeSceneModel model, int revision) {
        int[] candidates = model.lampMaskCandidates();
        int[] included = new int[candidates.length];
        List<Primitive> slots = new ArrayList<>();
        int includedCount = 0;
        int groups = 0;
        for (int entity : candidates) {
            int renderable = renderables.getInstance(entity);
            if (renderable == 0) continue;
            int count = renderables.getPrimitiveCount(renderable);
            Primitive[] entitySlots = new Primitive[count];
            boolean includedEntity = false;
            for (int primitive = 0; primitive < count; primitive++) {
                MaterialInstance original = renderables.getMaterialInstanceAt(renderable, primitive);
                int group = model.lampMaskGroup(entity, primitive, original);
                boolean opaque = occludes(original.getMaterial());
                entitySlots[primitive] = new Primitive(entity, primitive, original, opaque ? black : null, group);
                includedEntity |= opaque || group != 0;
                groups |= group;
            }
            if (!includedEntity) continue;
            included[includedCount++] = entity;
            for (Primitive slot : entitySlots) {
                slots.add(slot.unlit != null ? slot
                        : new Primitive(slot.entity, slot.primitive, slot.original, invisible(), slot.group));
            }
        }
        int[] next = Arrays.copyOf(included, includedCount);
        if (cachedModel != model || !Arrays.equals(entities, next)) entities = next;
        primitives = slots.toArray(NO_PRIMITIVES);
        emitterGroups = groups;
        cachedModel = model;
        cachedRevision = revision;
    }

    private MaterialInstance invisible() {
        if (invisible == null) {
            invisible = MaterialInstance.duplicate(black, "Non-occluding lamp mask surface");
            if (invisible == null) throw new IllegalStateException("Could not create a non-occluding mask material");
            invisible.setColorWrite(false);
            invisible.setDepthWrite(false);
            invisible.setStencilWrite(false);
        }
        return invisible;
    }

    private static boolean occludes(Material material) {
        Material.BlendingMode mode = material.getBlendingMode();
        return (mode == Material.BlendingMode.OPAQUE || mode == Material.BlendingMode.MASKED)
                && material.getRefractionMode() == Material.RefractionMode.NONE;
    }

}
