package com.havalh6.viewer;

import com.google.android.filament.Box;
import com.google.android.filament.Engine;
import com.google.android.filament.IndexBuffer;
import com.google.android.filament.RenderableManager;
import com.google.android.filament.Texture;
import com.google.android.filament.TextureSampler;
import com.google.android.filament.TransformManager;
import com.google.android.filament.VertexBuffer;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** The static striped sleeve under the arrows. Both directions use the same geometry. */
final class NativeScenePowerCable {
    private static final float RADIUS = .048f;
    private static final int LENGTH_SEGMENTS = 40;
    private static final int SIDES = 5;
    private static final int TEXELS = 36 * 32;

    private final Engine engine;
    private final NativeSceneGeometry geometry;
    private final NativeSceneGeometry.Quad sleeve;
    private final VertexBuffer vertices;
    private final IndexBuffer indices;
    private final TextureSampler sampler = new TextureSampler(TextureSampler.MagFilter.LINEAR);

    static Texture texture(Engine engine, NativeSceneGeometry geometry, int direction) {
        Texture texture = geometry.texture(TEXELS, 1);
        ByteBuffer data = ByteBuffer.allocateDirect(TEXELS * 4);
        for (int i = 0; i < TEXELS; i++) {
            int color = NativeScenePowerMotion.xrayTubePixel((i + .5f) / TEXELS, direction);
            data.put((byte) (color >>> 16)).put((byte) (color >>> 8)).put((byte) color).put((byte) (color >>> 24));
        }
        data.flip();
        texture.setImage(engine, 0, new Texture.PixelBufferDescriptor(data, Texture.Format.RGBA, Texture.Type.UBYTE));
        return texture;
    }

    static NativeScenePowerCable build(Engine engine, NativeSceneGeometry geometry, int root,
            NativeScenePowerPath path, Texture texture) {
        NativeSceneGeometry.Quad sleeve = geometry.quad("High-voltage cable sleeve", texture, true);
        return sleeve == null ? null : new NativeScenePowerCable(engine, geometry, root, path, sleeve);
    }

    private NativeScenePowerCable(Engine engine, NativeSceneGeometry geometry, int root,
            NativeScenePowerPath path, NativeSceneGeometry.Quad sleeve) {
        this.engine = engine;
        this.geometry = geometry;
        this.sleeve = sleeve;
        int vertexCount = (LENGTH_SEGMENTS + 1) * (SIDES + 1);
        int indexCount = LENGTH_SEGMENTS * SIDES * 6;
        ByteBuffer points = ByteBuffer.allocateDirect(vertexCount * NativeSceneGeometry.VERTEX_STRIDE).order(ByteOrder.nativeOrder());
        ByteBuffer faces = ByteBuffer.allocateDirect(indexCount * NativeSceneGeometry.INDEX_BYTES).order(ByteOrder.nativeOrder());
        NativeSceneGeometry.Bounds bounds = new NativeSceneGeometry.Bounds();
        float[] point = new float[4];
        float[] tangent = new float[3];
        for (int length = 0; length <= LENGTH_SEGMENTS; length++) {
            float u = length / (float) LENGTH_SEGMENTS;
            path.locate(u, point, tangent);
            // Build an orthonormal section even where the cable approaches vertical.
            float nx = -tangent[2], ny = 0, nz = tangent[0];
            float norm = (float) Math.hypot(nx, nz);
            if (norm < .01f) {
                nx = tangent[1];
                ny = -tangent[0];
                nz = 0;
                norm = (float) Math.hypot(nx, ny);
            }
            nx /= norm;
            ny /= norm;
            nz /= norm;
            float bx = tangent[1] * nz - tangent[2] * ny;
            float by = tangent[2] * nx - tangent[0] * nz;
            float bz = tangent[0] * ny - tangent[1] * nx;
            for (int side = 0; side <= SIDES; side++) {
                float v = side / (float) SIDES;
                double angle = v * 2 * Math.PI;
                float a = (float) Math.cos(angle) * RADIUS;
                float b = (float) Math.sin(angle) * RADIUS;
                float x = point[0] + a * nx + b * bx;
                float y = point[1] + a * ny + b * by;
                float z = point[2] + a * nz + b * bz;
                bounds.include(x, y, z);
                NativeSceneGeometry.vertex(points, x, y, z, u, v, 1f);
                if (length == LENGTH_SEGMENTS || side == SIDES) continue;
                short first = (short) (length * (SIDES + 1) + side);
                short next = (short) (first + SIDES + 1);
                faces.putShort(first).putShort((short) (first + 1)).putShort(next);
                faces.putShort(next).putShort((short) (first + 1)).putShort((short) (next + 1));
            }
        }
        points.flip();
        faces.flip();
        vertices = geometry.vertices(vertexCount);
        vertices.setBufferAt(engine, 0, points);
        indices = new IndexBuffer.Builder().indexCount(indexCount).bufferType(IndexBuffer.Builder.IndexType.USHORT).build(engine);
        indices.setBuffer(engine, faces);
        RenderableManager renderables = engine.getRenderableManager();
        int renderable = renderables.getInstance(sleeve.entity);
        renderables.setGeometryAt(renderable, 0, RenderableManager.PrimitiveType.TRIANGLES, vertices, indices);
        renderables.setAxisAlignedBoundingBox(renderable, new Box(bounds.x(), bounds.y(), bounds.z(),
                bounds.width() * .5f, bounds.height() * .5f, bounds.depth() * .5f));
        overlay(renderables, sleeve, 8);
        TransformManager transforms = engine.getTransformManager();
        transforms.setParent(transforms.getInstance(sleeve.entity), transforms.getInstance(root));
    }

    static void overlay(RenderableManager renderables, NativeSceneGeometry.Quad quad, int order) {
        int renderable = renderables.getInstance(quad.entity);
        renderables.setPriority(renderable, 6);
        renderables.setGlobalBlendOrderEnabledAt(renderable, 0, true);
        renderables.setBlendOrderAt(renderable, 0, order);
        quad.material.setDepthCulling(false);
        quad.material.setDepthWrite(false);
    }

    void show(Texture texture) {
        if (sleeve.texture != texture) {
            sleeve.material.setParameter("baseColorMap", texture, sampler);
            sleeve.texture = texture;
        }
        geometry.visible(sleeve, true);
    }

    void hide() {
        geometry.visible(sleeve, false);
    }

    void release() {
        geometry.destroy(sleeve);
        engine.destroyIndexBuffer(indices);
        engine.destroyVertexBuffer(vertices);
    }
}
