package com.havalh6.viewer;

import com.google.android.filament.Engine;
import com.google.android.filament.Material;
import com.google.android.filament.MaterialInstance;
import com.google.android.filament.RenderableManager;

import java.util.ArrayList;
import java.util.List;

/** Render-thread material overrides for the battery-cell mask pass. */
final class NativeCellMask {
    private static final Primitive[] NO_PRIMITIVES = new Primitive[0];
    private static final Cell[] NO_CELLS = new Cell[0];

    private static final class Cell {
        MaterialInstance plainMask;
        MaterialInstance shapedMask;
        MaterialInstance shapeSource;
        boolean needsPlainMask;
        float level;
    }

    private static final class Primitive {
        final int entity;
        final int index;
        final int cell;
        final boolean shaped;
        final MaterialInstance original;
        final MaterialInstance idle;
        int activeRenderable;

        Primitive(int entity, int index, int cell, boolean shaped, MaterialInstance original, MaterialInstance idle) {
            this.entity = entity;
            this.index = index;
            this.cell = cell;
            this.shaped = shaped;
            this.original = original;
            this.idle = idle;
        }
    }

    private final Engine engine;
    private final RenderableManager renderables;
    private final Material maskMaterial;
    private final MaterialInstance black;
    private MaterialInstance invisible;
    private NativeScenePowertrainFx cachedFx;
    private int[] cachedEntities;
    private Primitive[] primitives = NO_PRIMITIVES;
    private Cell[] cells = NO_CELLS;
    private int applied;
    private boolean hasEmitters;
    private boolean released;

    NativeCellMask(Engine engine, Material maskMaterial, MaterialInstance black) {
        this.engine = engine;
        renderables = engine.getRenderableManager();
        this.maskMaterial = maskMaterial;
        this.black = black;
    }

    /** Snapshot the latest powertrain colors before entering the mask pass. */
    boolean configure(NativeScenePowertrainFx fx, int[] powerEntities) {
        requireIdle();
        boolean changed = cachedFx != fx || cachedEntities != powerEntities;
        if (changed) {
            rebuild(fx, powerEntities);
            cachedFx = fx;
            cachedEntities = powerEntities;
        }

        boolean emitting = false;
        for (int i = 0; i < cells.length; i++) {
            Cell cell = cells[i];
            if (!cell.needsPlainMask && cell.shapeSource == null) continue;
            float emission = fx.maskCellEmission(i);
            float level = emission > 0f ? Math.min(1f, emission) : 0f;
            if (level != cell.level) {
                if (level > 0f) {
                    setMaskLevel(cell, i, level);
                }
                cell.level = level;
                changed = true;
            }
            emitting |= level > 0f;
        }
        hasEmitters = emitting;
        return changed;
    }

    boolean hasEmitters() { return hasEmitters; }

    private void setMaskLevel(Cell cell, int index, float level) {
        if (cell.needsPlainMask) {
            if (cell.plainMask == null) {
                cell.plainMask = maskMaterial.createInstance("Battery cell mask " + index);
                if (cell.plainMask == null) throw new IllegalStateException("Could not create battery cell mask");
            }
            cell.plainMask.setParameter("level", level);
        }
        if (cell.shapeSource == null) return;
        if (cell.shapedMask == null) {
            // Duplicate the beauty instance so both passes use exactly the
            // same position deformation and the same pack dimensions.
            cell.shapedMask = MaterialInstance.duplicate(cell.shapeSource, "Shaped battery cell mask " + index);
            if (cell.shapedMask == null) throw new IllegalStateException("Could not create shaped battery cell mask");
            cell.shapedMask.setParameter("power", 0f, 1f);
        }
        cell.shapedMask.setParameter(NativeScenePowertrainFx.CELL_MASK_LEVEL, level);
    }

    void begin() {
        requireIdle();
        if (!hasEmitters) return;
        try {
            while (applied < primitives.length) {
                Primitive primitive = primitives[applied++];
                primitive.activeRenderable = renderables.getInstance(primitive.entity);
                if (primitive.activeRenderable == 0) continue;
                Cell cell = primitive.cell >= 0 ? cells[primitive.cell] : null;
                MaterialInstance material = primitive.idle;
                if (cell != null && cell.level > 0f) {
                    material = primitive.shaped ? cell.shapedMask : cell.plainMask;
                }
                renderables.setMaterialInstanceAt(primitive.activeRenderable, primitive.index, material);
            }
        } catch (RuntimeException | Error failure) {
            try {
                end();
            } catch (RuntimeException | Error restoreFailure) {
                failure.addSuppressed(restoreFailure);
            }
            throw failure;
        }
    }

    void end() {
        Throwable failure = null;
        while (applied > 0) {
            Primitive primitive = primitives[--applied];
            int renderable = primitive.activeRenderable;
            primitive.activeRenderable = 0;
            if (renderable == 0) continue;
            try {
                renderables.setMaterialInstanceAt(renderable, primitive.index, primitive.original);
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
            released = true;
            hasEmitters = false;
            cachedFx = null;
            cachedEntities = null;
            primitives = NO_PRIMITIVES;
            releaseCells();
            if (invisible != null) {
                engine.destroyMaterialInstance(invisible);
                invisible = null;
            }
        }
    }

    private void requireIdle() {
        if (released || applied != 0) throw new IllegalStateException("Battery cell mask pass is unavailable");
    }

    private void rebuild(NativeScenePowertrainFx fx, int[] entities) {
        releaseCells();
        int count = fx == null || entities == null || entities.length == 0 ? 0 : fx.maskCellCount();
        if (count == 0) {
            primitives = NO_PRIMITIVES;
            return;
        }
        cells = new Cell[count];
        for (int i = 0; i < count; i++) cells[i] = new Cell();
        List<Primitive> slots = new ArrayList<>();
        for (int entity : entities) {
            int renderable = renderables.getInstance(entity);
            if (renderable == 0) continue;
            int primitiveCount = renderables.getPrimitiveCount(renderable);
            for (int index = 0; index < primitiveCount; index++) {
                MaterialInstance original = renderables.getMaterialInstanceAt(renderable, index);
                Material material = original.getMaterial();
                boolean opaque = material.getBlendingMode() == Material.BlendingMode.OPAQUE
                        && material.getRefractionMode() == Material.RefractionMode.NONE;
                int cell = opaque ? fx.maskCellIndex(entity, index) : -1;
                boolean shaped = cell >= 0 && material.hasParameter(NativeScenePowertrainFx.CELL_MASK_LEVEL);
                if (cell >= 0) {
                    if (shaped) cells[cell].shapeSource = original;
                    else cells[cell].needsPlainMask = true;
                }
                slots.add(new Primitive(entity, index, cell, shaped, original, opaque ? black : invisible()));
            }
        }
        primitives = slots.toArray(NO_PRIMITIVES);
    }

    private void releaseCells() {
        for (Cell cell : cells) {
            if (cell.plainMask != null) engine.destroyMaterialInstance(cell.plainMask);
            if (cell.shapedMask != null) engine.destroyMaterialInstance(cell.shapedMask);
        }
        cells = NO_CELLS;
    }

    private MaterialInstance invisible() {
        if (invisible == null) {
            invisible = MaterialInstance.duplicate(black, "Non-occluding battery mask surface");
            if (invisible == null) throw new IllegalStateException("Could not create non-occluding battery mask");
            invisible.setColorWrite(false);
            invisible.setDepthWrite(false);
            invisible.setStencilWrite(false);
        }
        return invisible;
    }
}
