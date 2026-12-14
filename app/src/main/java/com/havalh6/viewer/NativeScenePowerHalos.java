package com.havalh6.viewer;

import com.google.android.filament.Colors;
import com.google.android.filament.Engine;
import com.google.android.filament.RenderableManager;
import com.google.android.filament.Texture;
import com.google.android.filament.TransformManager;

import java.nio.ByteBuffer;

/** Camera-facing highlights confined to the hardware that is currently working. */
final class NativeScenePowerHalos {
    private static final int SIZE = 64;

    private static final class Part {
        float x, y, z, diameter;
        boolean positioned;
        NativeSceneGeometry.Quad sprite;
    }

    private final Engine engine;
    private final NativeSceneGeometry geometry;
    private final RenderableManager renderables;
    private final TransformManager transforms;
    private final Part[] parts = {new Part(), new Part(), new Part(), new Part()};
    private final float[] world = new float[16];
    private Texture texture;
    private float viewX = Float.NaN, viewY, viewZ;
    private boolean moved;

    NativeScenePowerHalos(Engine engine, NativeSceneGeometry geometry) {
        this.engine = engine;
        this.geometry = geometry;
        renderables = engine.getRenderableManager();
        transforms = engine.getTransformManager();
    }

    void fit(int index, int entity) {
        Part part = parts[index];
        NativeSceneGeometry.Bounds bounds = new NativeSceneGeometry.Bounds();
        if (entity != 0) includeBounds(entity, bounds);
        part.diameter = bounds.valid() ? .85f * Math.max(bounds.width(), Math.max(bounds.height(), bounds.depth())) : 0f;
        if (part.diameter > 0f) {
            part.x = bounds.x();
            part.y = bounds.y();
            part.z = bounds.z();
        }
        part.positioned = false;
    }

    private void includeBounds(int entity, NativeSceneGeometry.Bounds bounds) {
        int node = transforms.getInstance(entity);
        if (node == 0) return;
        int renderable = renderables.getInstance(entity);
        if (renderable != 0) {
            bounds.include(NativeSceneGeometry.Bounds.of(renderables.getAxisAlignedBoundingBox(renderable, null),
                    transforms.getWorldTransform(node, world)));
        }
        if (transforms.getChildCount(node) != 0) {
            for (int child : transforms.getChildren(node, null)) includeBounds(child, bounds);
        }
    }

    void camera(float[] position) {
        moved = viewX != position[0] || viewY != position[1] || viewZ != position[2];
        viewX = position[0];
        viewY = position[1];
        viewZ = position[2];
    }

    void update(int index, int color, float opacity) {
        Part part = parts[index];
        if (opacity <= 0f || part.diameter <= 0f) {
            geometry.visible(part.sprite, false);
            part.positioned = false;
            return;
        }
        if (part.sprite == null) {
            if (texture == null) texture = createTexture();
            part.sprite = geometry.quad("Powertrain part halo", texture, true);
            if (part.sprite == null) return;
            NativeScenePowerCable.overlay(renderables, part.sprite, 7);
        }
        if (!part.positioned || moved) {
            float x = viewX - part.x, y = viewY - part.y, z = viewZ - part.z;
            float pitch = -(float) Math.toDegrees(Math.atan2(y, Math.hypot(x, z)));
            float yaw = (float) Math.toDegrees(Math.atan2(x, z));
            geometry.place(part.sprite, part.x, part.y, part.z, part.diameter, part.diameter, pitch, yaw, 0);
            part.positioned = true;
        }
        part.sprite.material.setParameter("baseColorFactor", Colors.RgbaType.SRGB, ((color >>> 16) & 255) / 255f,
                ((color >>> 8) & 255) / 255f, (color & 255) / 255f, opacity);
        geometry.visible(part.sprite, true);
    }

    private Texture createTexture() {
        Texture image = geometry.texture(SIZE, SIZE);
        ByteBuffer pixels = ByteBuffer.allocateDirect(SIZE * SIZE * 4);
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                float radius = (float) Math.hypot((x + .5) * 2 / SIZE - 1, (y + .5) * 2 / SIZE - 1);
                int alpha = Math.round(255 * NativeScenePowerMotion.xrayHaloFalloff(radius));
                pixels.put((byte) 255).put((byte) 255).put((byte) 255).put((byte) alpha);
            }
        }
        pixels.flip();
        image.setImage(engine, 0, new Texture.PixelBufferDescriptor(pixels, Texture.Format.RGBA, Texture.Type.UBYTE));
        return image;
    }

    void hide() {
        for (Part part : parts) geometry.visible(part.sprite, false);
    }

    void release() {
        for (Part part : parts) geometry.destroy(part.sprite);
        if (texture != null) engine.destroyTexture(texture);
    }
}
