package com.havalh6.viewer;

import android.os.Handler;
import android.os.Looper;

import com.google.android.filament.Engine;
import com.google.android.filament.IndexBuffer;
import com.google.android.filament.Material;
import com.google.android.filament.Texture;
import com.google.android.filament.TransformManager;
import com.google.android.filament.VertexBuffer;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** One transparent draw per HV lane. Draw the nine halos first, then the four-sided cones. */
final class NativeScenePowerArrows {
    static final int COUNT = 9;
    static final int VERTICES = COUNT * 9;
    static final int INDICES = COUNT * 24;
    private static final float LENGTH = .052f;
    private static final float RADIUS = .020f;
    private static final float GLOW = LENGTH * 3.4f * .5f;
    private static final int SIZE = 32;
    private static final int HEIGHT = 2 * SIZE + 4;

    private static final class Upload {
        final ByteBuffer bytes = allocate(VERTICES * NativeSceneGeometry.VERTEX_STRIDE);
        boolean pending;
        final Runnable done = () -> pending = false;
    }

    private final Upload[] uploads = {new Upload(), new Upload(), new Upload()};
    private final Handler handler = new Handler(Looper.myLooper());
    private final Engine engine;
    private final NativeSceneGeometry geometry;
    private final VertexBuffer vertices;
    private final IndexBuffer indices;
    private final NativeSceneGeometry.Quad batch;
    private final float[] point = new float[4], tangent = new float[3];

    NativeScenePowerArrows(Engine engine, NativeSceneGeometry geometry, int root, Texture atlas, Material program) {
        this.engine = engine;
        this.geometry = geometry;
        ByteBuffer faces = allocate(INDICES * NativeSceneGeometry.INDEX_BYTES);
        indices(faces);
        faces.flip();
        vertices = geometry.vertices(VERTICES);
        indices = new IndexBuffer.Builder().indexCount(INDICES).bufferType(IndexBuffer.Builder.IndexType.USHORT).build(engine);
        indices.setBuffer(engine, faces);
        batch = geometry.powerArrows(vertices, indices, atlas, program);
        if (batch == null) return;
        NativeScenePowerCable.overlay(engine.getRenderableManager(), batch, 9);
        TransformManager transforms = engine.getTransformManager();
        transforms.setParent(transforms.getInstance(batch.entity), transforms.getInstance(root));
    }

    private static ByteBuffer allocate(int bytes) {
        return ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder());
    }

    static Texture atlas(Engine engine, NativeSceneGeometry geometry) {
        Texture texture = geometry.texture(SIZE, HEIGHT);
        ByteBuffer data = allocate(SIZE * HEIGHT * 4);
        pixels(data);
        data.flip();
        texture.setImage(engine, 0, new Texture.PixelBufferDescriptor(data, Texture.Format.RGBA, Texture.Type.UBYTE));
        return texture;
    }

    static void pixels(ByteBuffer data) {
        for (int y = 0; y < HEIGHT; y++) {
            for (int x = 0; x < SIZE; x++) {
                if (y >= SIZE && y < SIZE + 4) {
                    data.putInt(-1);
                    continue;
                }
                boolean drive = y < SIZE;
                int row = drive ? y : y - SIZE - 4;
                float r = (float) Math.hypot((x + .5) * 2 / SIZE - 1, (row + .5) * 2 / SIZE - 1);
                int alpha = Math.round(255 * .30f * NativeScenePowerMotion.xrayHaloFalloff(r));
                data.put((byte) 0xbf).put((byte) (drive ? 0xe4 : 0xff)).put((byte) (drive ? 0xff : 0xdd)).put((byte) alpha);
            }
        }
    }

    static void indices(ByteBuffer out) {
        for (int i = 0; i < COUNT; i++) {
            short a = (short) (i * 9);
            out.putShort(a).putShort((short) (a + 1)).putShort((short) (a + 2));
            out.putShort(a).putShort((short) (a + 2)).putShort((short) (a + 3));
        }
        for (int i = 0; i < COUNT; i++) {
            short tip = (short) (i * 9 + 4);
            for (int side = 0; side < 4; side++) {
                out.putShort(tip).putShort((short) (tip + 1 + (side + 1) % 4)).putShort((short) (tip + 1 + side));
            }
            out.putShort((short) (tip + 1)).putShort((short) (tip + 2)).putShort((short) (tip + 3));
            out.putShort((short) (tip + 1)).putShort((short) (tip + 3)).putShort((short) (tip + 4));
        }
    }

    void show(NativeScenePowerPath path, int direction, long elapsedMs, float[] cameraBack) {
        if (batch == null) return;
        for (Upload upload : uploads) {
            if (upload.pending) continue;
            ByteBuffer out = upload.bytes;
            out.clear();
            // Rotate the camera's +Z axis into the rig's local coordinates.
            write(out, path, direction, elapsedMs, -cameraBack[2], cameraBack[1], cameraBack[0], point, tangent);
            out.flip();
            upload.pending = true;
            vertices.setBufferAt(engine, 0, out, 0, out.remaining(), handler, upload.done);
            geometry.visible(batch, true);
            return;
        }
    }

    static void write(ByteBuffer out, NativeScenePowerPath path, int direction, long elapsedMs,
            float dx, float dy, float dz, float[] point, float[] tangent) {
        // Like THREE.Sprite, keep all halos parallel to the image plane.
        float h = (float) Math.sqrt(dx * dx + dz * dz);
        float length = Math.max(.00001f, (float) Math.sqrt(h * h + dy * dy));
        float rx = h > .00001f ? GLOW * dz / h : GLOW;
        float rz = h > .00001f ? -GLOW * dx / h : 0;
        float ux = rz * dy / length, uy = GLOW * h / length, uz = -rx * dy / length;
        float phase = NativeScenePowerMotion.phase(elapsedMs, 2500);
        float low = (direction > 0 ? .5f : SIZE + 4.5f) / HEIGHT;
        float high = low + (SIZE - 1f) / HEIGHT;
        for (int i = 0; i < COUNT; i++) {
            float u = (phase + i / (float) COUNT) % 1f;
            path.locate(direction > 0 ? u : 1f - u, point, tangent);
            float x = point[0], y = point[1], z = point[2];
            NativeSceneGeometry.vertex(out, x-rx-ux, y-uy, z-rz-uz, 0, low, 1);
            NativeSceneGeometry.vertex(out, x+rx-ux, y-uy, z+rz-uz, 1, low, 1);
            NativeSceneGeometry.vertex(out, x+rx+ux, y+uy, z+rz+uz, 1, high, 1);
            NativeSceneGeometry.vertex(out, x-rx+ux, y+uy, z-rz+uz, 0, high, 1);

            // The HTML cone tip sits on the sample. Rotate +Z onto its trailing axis.
            NativeSceneGeometry.vertex(out, x, y, z, .5f, .5f, 1);
            float sign = direction > 0 ? -1 : 1;
            float tx = sign * tangent[0], ty = sign * tangent[1], tz = sign * tangent[2];
            float w = 1f + tz;
            float norm = tx * tx + ty * ty + w * w;
            float k = norm > 1e-12f ? 2f / norm : 0f;
            float ax = k == 0 ? -RADIUS : RADIUS * (1f - tx * tx * k);
            float ay = -RADIUS * tx * ty * k, az = -RADIUS * tx * w * k;
            float bx = ay, by = RADIUS * (1f - ty * ty * k), bz = -RADIUS * ty * w * k;
            x += tx * LENGTH;
            y += ty * LENGTH;
            z += tz * LENGTH;
            NativeSceneGeometry.vertex(out, x+ax, y+ay, z+az, .5f, .5f, 1);
            NativeSceneGeometry.vertex(out, x+bx, y+by, z+bz, .5f, .5f, 1);
            NativeSceneGeometry.vertex(out, x-ax, y-ay, z-az, .5f, .5f, 1);
            NativeSceneGeometry.vertex(out, x-bx, y-by, z-bz, .5f, .5f, 1);
        }
    }

    void hide() { geometry.visible(batch, false); }

    void release() {
        geometry.destroy(batch);
        engine.destroyIndexBuffer(indices);
        engine.destroyVertexBuffer(vertices);
    }
}
