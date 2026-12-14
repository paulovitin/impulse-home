package com.havalh6.viewer;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.opengl.Matrix;

import com.google.android.filament.Box;
import com.google.android.filament.Engine;
import com.google.android.filament.IndexBuffer;
import com.google.android.filament.Material;
import com.google.android.filament.MaterialInstance;
import com.google.android.filament.RenderableManager;
import com.google.android.filament.Scene;
import com.google.android.filament.Texture;
import com.google.android.filament.TextureSampler;
import com.google.android.filament.TransformManager;
import com.google.android.filament.VertexBuffer;
import com.google.android.filament.android.TextureHelper;
import com.google.android.filament.gltfio.MaterialProvider;
import com.google.android.filament.gltfio.UbershaderProvider;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

final class NativeSceneGeometry {
    // Filament's shared FLOAT vertex attributes and USHORT indices on API 23+.
    static final int INDEX_BYTES = Short.SIZE / Byte.SIZE;
    private static final int FLOAT_BYTES = Float.SIZE / Byte.SIZE;
    static final int VERTEX_STRIDE = 15 * FLOAT_BYTES;
    private static final int TYRE_SEGMENTS = 48;

    static final class Quad {
        final int entity;
        final MaterialInstance material;
        boolean visible;
        Texture texture;

        Quad(int entity, MaterialInstance material) {
            this.entity = entity;
            this.material = material;
        }
    }

    static final class Bounds {
        float minX = Float.POSITIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY;
        float minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY;
        float maxY = Float.NEGATIVE_INFINITY;
        float maxZ = Float.NEGATIVE_INFINITY;

        boolean valid() {
            return Float.isFinite(minX) && Float.isFinite(maxX);
        }

        float x() { return (minX + maxX) * 0.5f; }
        float y() { return (minY + maxY) * 0.5f; }
        float z() { return (minZ + maxZ) * 0.5f; }

        float width() { return maxX - minX; }
        float height() { return maxY - minY; }
        float depth() { return maxZ - minZ; }

        void include(float x, float y, float z) {
            minX = Math.min(minX, x);
            minY = Math.min(minY, y);
            minZ = Math.min(minZ, z);
            maxX = Math.max(maxX, x);
            maxY = Math.max(maxY, y);
            maxZ = Math.max(maxZ, z);
        }

        void include(Bounds other) {
            if (other.valid()) {
                include(other.minX, other.minY, other.minZ);
                include(other.maxX, other.maxY, other.maxZ);
            }
        }

        static Bounds of(Box box, float[] transform) {
            Bounds result = new Bounds();
            float[] center = box.getCenter();
            float[] half = box.getHalfExtent();
            for (int i = 0; i < 8; i++) {
                float x = center[0] + ((i & 1) == 0 ? -half[0] : half[0]);
                float y = center[1] + ((i & 2) == 0 ? -half[1] : half[1]);
                float z = center[2] + ((i & 4) == 0 ? -half[2] : half[2]);
                result.include(
                        transform[0] * x + transform[4] * y + transform[8] * z + transform[12],
                        transform[1] * x + transform[5] * y + transform[9] * z + transform[13],
                        transform[2] * x + transform[6] * y + transform[10] * z + transform[14]);
            }
            return result;
        }
    }

    private NativePlate plate;
    private final Engine engine;
    private final Scene scene;
    private final UbershaderProvider provider;
    private final VertexBuffer vertices;
    private final IndexBuffer indices;
    private VertexBuffer cylinderVertices;
    private IndexBuffer cylinderIndices;
    private VertexBuffer curtainFrameVertices;
    private IndexBuffer curtainFrameIndices;
    private final TextureSampler sampler = new TextureSampler(TextureSampler.MagFilter.LINEAR);
    private final float[] local = new float[16];
    private final float[] world = new float[16];
    private final float[] inverse = new float[16];

    NativeSceneGeometry(Engine engine, Scene scene, UbershaderProvider provider) {
        this.engine = engine;
        this.scene = scene;
        this.provider = provider;
        vertices = vertices(4);
        ByteBuffer data = ByteBuffer.allocateDirect(4 * VERTEX_STRIDE).order(ByteOrder.nativeOrder());
        vertex(data, -0.5f, -0.5f, 0, 0, 1);
        vertex(data, 0.5f, -0.5f, 0, 1, 1);
        vertex(data, 0.5f, 0.5f, 0, 1, 0);
        vertex(data, -0.5f, 0.5f, 0, 0, 0);
        data.flip();
        vertices.setBufferAt(engine, 0, data);

        indices = new IndexBuffer.Builder().indexCount(6).bufferType(IndexBuffer.Builder.IndexType.USHORT)
                .build(engine);
        ByteBuffer order = ByteBuffer.allocateDirect(6 * INDEX_BYTES).order(ByteOrder.nativeOrder());
        order.asShortBuffer().put(new short[] {0, 1, 2, 2, 3, 0});
        indices.setBuffer(engine, order);
    }

    VertexBuffer vertices(int count) {
        return new VertexBuffer.Builder().vertexCount(count).bufferCount(1)
                .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, VERTEX_STRIDE)
                .attribute(VertexBuffer.VertexAttribute.UV0, 0, VertexBuffer.AttributeType.FLOAT2, 3 * FLOAT_BYTES, VERTEX_STRIDE)
                .attribute(VertexBuffer.VertexAttribute.UV1, 0, VertexBuffer.AttributeType.FLOAT2, 5 * FLOAT_BYTES, VERTEX_STRIDE)
                .attribute(VertexBuffer.VertexAttribute.TANGENTS, 0, VertexBuffer.AttributeType.FLOAT4, 7 * FLOAT_BYTES, VERTEX_STRIDE)
                .attribute(VertexBuffer.VertexAttribute.COLOR, 0, VertexBuffer.AttributeType.FLOAT4, 11 * FLOAT_BYTES, VERTEX_STRIDE)
                .build(engine);
    }

    private static void vertex(ByteBuffer data, float x, float y, float z, float u, float v) {
        vertex(data, x, y, z, u, v, 1f);
    }

    static void vertex(ByteBuffer data, float x, float y, float z, float u, float v, float alpha) {
        data.putFloat(x).putFloat(y).putFloat(z);
        data.putFloat(u).putFloat(v).putFloat(u).putFloat(v);
        data.putFloat(0).putFloat(0).putFloat(0).putFloat(1);
        data.putFloat(alpha).putFloat(alpha).putFloat(alpha).putFloat(alpha);
    }

    Quad quad(String name, Texture texture, boolean transparent) {
        return unlitMesh(name, texture, transparent, RenderableManager.PrimitiveType.TRIANGLES,
                vertices, indices, new Box(0, 0, 0, 0.5f, 0.5f, 0.005f));
    }

    Quad ground(MaterialInstance material, Texture texture) {
        material.setParameter("floorMap", texture, sampler);
        return mesh(material, RenderableManager.PrimitiveType.TRIANGLES,
                vertices, indices, new Box(0, 0, 0, 0.5f, 0.5f, 0.005f));
    }

    Quad roofCurtain() {
        MaterialProvider.MaterialKey key = new MaterialProvider.MaterialKey();
        key.doubleSided = true;
        MaterialInstance material = provider.createMaterialInstance(key, new int[8], "Roof shade", "");
        if (material == null) return null;
        // Match the curtain as seen through the smoked glass in the Web renderer.
        material.setParameter("baseColorFactor", .25f, .24f, .23f, 1f);
        material.setParameter("metallicFactor", .05f);
        material.setParameter("roughnessFactor", .90f);
        return mesh(material, RenderableManager.PrimitiveType.TRIANGLES, vertices, indices,
                new Box(0, 0, 0, 0.5f, 0.5f, 0.005f));
    }

    // All three non-GT trims share the HEV opening. Cache the ring with the
    // other static geometry and leave the center empty as the blind rolls up.
    Quad curtainFrame(float width, float depth) {
        MaterialProvider.MaterialKey key = new MaterialProvider.MaterialKey();
        MaterialInstance material = provider.createMaterialInstance(key, new int[8], "Curtain frame", "");
        if (material == null) return null;
        // The bundled body has no SunRoof Structure mesh. Use the Web fallback.
        material.setParameter("baseColorFactor", 136f/255, 136f/255, 136f/255, 1f);
        material.setParameter("metallicFactor", .5f);
        material.setParameter("roughnessFactor", .35f);
        if (curtainFrameVertices == null) {
            ByteBuffer data = ByteBuffer.allocateDirect(8 * VERTEX_STRIDE).order(ByteOrder.nativeOrder());
            ByteBuffer order = ByteBuffer.allocateDirect(24 * INDEX_BYTES).order(ByteOrder.nativeOrder());
            writeCurtainFrame(data, order, width, depth);
            data.flip();
            order.flip();
            curtainFrameVertices = vertices(8);
            curtainFrameVertices.setBufferAt(engine,0,data);
            curtainFrameIndices = new IndexBuffer.Builder().indexCount(24)
                    .bufferType(IndexBuffer.Builder.IndexType.USHORT).build(engine);
            curtainFrameIndices.setBuffer(engine,order);
        }
        return mesh(material, RenderableManager.PrimitiveType.TRIANGLES, curtainFrameVertices,
                curtainFrameIndices, new Box(0, 0, 0, width/2 + .05f, depth/2 + .05f, .005f));
    }

    static void writeCurtainFrame(ByteBuffer data, ByteBuffer order, float width, float depth) {
        for (int i=0;i<4;i++) {
            int x = i==0 || i==3 ? -1 : 1;
            int y = i<2 ? -1 : 1;
            vertex(data,x*(width/2 + .05f),y*(depth/2 + .05f),0,0,0);
            vertex(data,x*width/2,y*depth/2,0,0,0);
            short outer = (short)(2*i), next = (short)((outer+2)%8);
            order.putShort(outer).putShort(next).putShort((short)(next+1));
            order.putShort(outer).putShort((short)(next+1)).putShort((short)(outer+1));
        }
    }

    Quad tireBand(MaterialInstance material) {
        if (cylinderVertices == null) buildCylinder();
        return mesh(material, RenderableManager.PrimitiveType.TRIANGLES,
                cylinderVertices, cylinderIndices,
                new Box(0, 0, 0, 1f, 1f, 0.5f));
    }

    Quad windLine(VertexBuffer vertices, IndexBuffer indices, MaterialInstance material) {
        return mesh(material, RenderableManager.PrimitiveType.LINES,
                vertices, indices, new Box(0, 0, 0, 25f, 25f, 25f));
    }

    private Quad unlitMesh(String name, Texture texture, boolean transparent,
            RenderableManager.PrimitiveType type, VertexBuffer vertexBuffer, IndexBuffer indexBuffer, Box bounds) {
        MaterialProvider.MaterialKey key = new MaterialProvider.MaterialKey();
        key.unlit = true;
        key.doubleSided = false;
        key.hasBaseColorTexture = texture != null;
        key.alphaMode = transparent ? 2 : 0; // glTF cgltf_alpha_mode_blend / opaque
        MaterialInstance material = provider.createMaterialInstance(key, new int[8], name, "");
        if (material == null) return null;
        material.setParameter("baseColorFactor", 1f, 1f, 1f, 1f);
        if (texture != null) material.setParameter("baseColorMap", texture, sampler);
        Quad quad = mesh(material, type, vertexBuffer, indexBuffer, bounds);
        quad.texture = texture;
        return quad;
    }

    private Quad mesh(MaterialInstance material, RenderableManager.PrimitiveType type, VertexBuffer vertexBuffer,
            IndexBuffer indexBuffer, Box bounds) {
        int entity = engine.getEntityManager().create();
        new RenderableManager.Builder(1).geometry(0, type, vertexBuffer, indexBuffer)
                .boundingBox(bounds).culling(type != RenderableManager.PrimitiveType.LINES)
                .castShadows(false).receiveShadows(false).material(0, material).build(engine, entity);
        return new Quad(entity, material);
    }

    private void buildCylinder() {
        int count = (TYRE_SEGMENTS + 1) * 2;
        ByteBuffer coordinates = ByteBuffer.allocateDirect(count * VERTEX_STRIDE).order(ByteOrder.nativeOrder());
        ByteBuffer triangles = ByteBuffer.allocateDirect(TYRE_SEGMENTS * 6 * INDEX_BYTES).order(ByteOrder.nativeOrder());
        for (int i = 0; i <= TYRE_SEGMENTS; i++) {
            float fraction = (float) i / TYRE_SEGMENTS;
            double angle = fraction * 2.0 * Math.PI;
            float x = (float) Math.cos(angle);
            float y = (float) Math.sin(angle);
            float alpha = NativeScenePowerMotion.xrayTireBandContact(y);
            vertex(coordinates, x, y, -0.5f, fraction, 0, alpha);
            vertex(coordinates, x, y, 0.5f, fraction, 1, alpha);
            if (i == TYRE_SEGMENTS) continue;
            short low = (short) (i * 2);
            short high = (short) (low + 1);
            short nextLow = (short) (low + 2);
            short nextHigh = (short) (low + 3);
            triangles.putShort(low).putShort(nextLow).putShort(nextHigh);
            triangles.putShort(low).putShort(nextHigh).putShort(high);
        }
        coordinates.flip();
        triangles.flip();
        cylinderVertices = vertices(count);
        cylinderVertices.setBufferAt(engine, 0, coordinates);
        cylinderIndices = new IndexBuffer.Builder().indexCount(TYRE_SEGMENTS * 6)
                .bufferType(IndexBuffer.Builder.IndexType.USHORT).build(engine);
        cylinderIndices.setBuffer(engine, triangles);
    }

    void visible(Quad quad, boolean visible) {
        if (quad == null || quad.visible == visible) return;
        quad.visible = visible;
        if (visible) scene.addEntity(quad.entity);
        else scene.removeEntity(quad.entity);
    }

    void place(Quad quad, float x, float y, float z, float width, float height, float pitch, float yaw,
            int parent) {
        if (quad == null) return;
        Matrix.setIdentityM(world, 0);
        Matrix.translateM(world, 0, x, y, z);
        if (yaw != 0) Matrix.rotateM(world, 0, yaw, 0, 1, 0);
        if (pitch != 0) Matrix.rotateM(world, 0, pitch, 1, 0, 0);
        Matrix.scaleM(world, 0, width, height, 1);
        TransformManager transforms = engine.getTransformManager();
        int node = transforms.getInstance(quad.entity);
        if (parent == 0) {
            transforms.setTransform(node, world);
            return;
        }
        int parentTransform = transforms.getInstance(parent);
        if (transforms.getParent(node) != parent) transforms.setParent(node, parentTransform);
        if (Matrix.invertM(inverse, 0, transforms.getWorldTransform(parentTransform, local), 0)) {
            Matrix.multiplyMM(local, 0, inverse, 0, world, 0);
            transforms.setTransform(node, local);
        }
    }

    Texture texture(int width, int height) {
        return new Texture.Builder().width(width).height(height).levels(1)
                .format(Texture.InternalFormat.SRGB8_A8).build(engine);
    }

    Texture gradient(int red, int green, int blue, float intensity, float falloff) {
        int size = 64;
        ByteBuffer data = ByteBuffer.allocateDirect(size * size * 4);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                float u = 2f * (x + 0.5f) / size - 1f;
                float v = 2f * (y + 0.5f) / size - 1f;
                float alpha = intensity * (float) Math.pow(Math.max(0f, 1f - u * u - v * v), falloff);
                data.put((byte) red).put((byte) green).put((byte) blue).put((byte) (alpha * 255));
            }
        }
        data.flip();
        Texture result = texture(size, size);
        result.setImage(engine, 0, new Texture.PixelBufferDescriptor(data, Texture.Format.RGBA, Texture.Type.UBYTE));
        return result;
    }

    Quad powerArrows(VertexBuffer arrows, IndexBuffer faces, Texture atlas, Material program) {
        // Rig-local metres, including the glow extending beyond either end of the cable.
        Box bounds = new Box(0, 0, 0, 3, 3, 3);
        if (program == null) {
            return unlitMesh("High-voltage arrows", atlas, true, RenderableManager.PrimitiveType.TRIANGLES,
                    arrows, faces, bounds);
        }
        MaterialInstance material = program.createInstance("High-voltage arrows");
        material.setParameter("atlas", atlas, sampler);
        Quad quad = mesh(material, RenderableManager.PrimitiveType.TRIANGLES, arrows, faces, bounds);
        quad.texture = atlas;
        return quad;
    }

    Texture chargeRing() {
        int size = 128;
        ByteBuffer buffer = ByteBuffer.allocateDirect(size * size * 4);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                float u = 2f * (x + 0.5f) / size - 1f;
                float v = 2f * (y + 0.5f) / size - 1f;
                double radius = Math.hypot(u, v) * NativeScenePowerMotion.CHARGE_RING_TEXTURE_RADIUS;
                double band = (radius - .91) / .09;
                double core = Math.sin(Math.PI * Math.max(0, Math.min(1, band)));
                double outside = Math.max(-band, band - 1);
                double halo = outside >= 0 ? Math.exp(-outside * outside * 8) * .46 : 0;
                double edge = Math.exp(-Math.pow(Math.min(Math.abs(band), Math.abs(band - 1)) * 12, 2)) * .30;
                int white = (int) (255 * Math.min(1, .35 * (1 - core) + halo + edge));
                int alpha = (int) (255 * Math.max(core, Math.max(halo, edge)));
                buffer.put((byte) white).put((byte) 255).put((byte) white).put((byte) alpha);
            }
        }
        buffer.flip();
        Texture ring = texture(size, size);
        ring.setImage(engine, 0, new Texture.PixelBufferDescriptor(buffer, Texture.Format.RGBA, Texture.Type.UBYTE));
        return ring;
    }

    void setChargeText(Texture texture, String text) {
        int width = texture.getWidth(0);
        int height = texture.getHeight(0);
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(bitmap);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(height * 0.78f);
            if (paint.measureText(text) > width * 0.88f) {
                paint.setTextSize(paint.getTextSize() * (width * 0.88f / paint.measureText(text)));
            }
            float baseline = (height - paint.ascent() - paint.descent()) / 2f;
            paint.setColor(Color.WHITE);
            paint.setShadowLayer(7, 0, 0, 0x8800ff00);
            canvas.drawText(text, width / 2f, baseline, paint);
            paint.clearShadowLayer();
            paint.setColor(0xf200ff00);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(3.2f);
            canvas.drawText(text, width / 2f, baseline, paint);
            TextureHelper.setBitmap(engine, texture, 0, bitmap);
        } finally {
            bitmap.recycle();
        }
    }

    void setPlate(Texture texture, String text, AssetManager assets) {
        if (plate == null) plate = new NativePlate(assets);
        Bitmap bitmap = Bitmap.createBitmap(texture.getWidth(0), texture.getHeight(0), Bitmap.Config.ARGB_8888);
        try {
            plate.draw(new Canvas(bitmap), text);
            TextureHelper.setBitmap(engine, texture, 0, bitmap);
        } finally {
            bitmap.recycle();
        }
    }

    void destroy(Quad quad) {
        if (quad == null) return;
        visible(quad, false);
        engine.destroyEntity(quad.entity);
        engine.getEntityManager().destroy(quad.entity);
        engine.destroyMaterialInstance(quad.material);
    }

    void release() {
        if (curtainFrameIndices != null) engine.destroyIndexBuffer(curtainFrameIndices);
        if (curtainFrameVertices != null) engine.destroyVertexBuffer(curtainFrameVertices);
        if (cylinderIndices != null) engine.destroyIndexBuffer(cylinderIndices);
        if (cylinderVertices != null) engine.destroyVertexBuffer(cylinderVertices);
        engine.destroyIndexBuffer(indices);
        engine.destroyVertexBuffer(vertices);
    }
}
