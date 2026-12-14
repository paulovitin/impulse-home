package com.havalh6.viewer;

import android.content.res.AssetManager;
import android.os.Handler;

import com.google.android.filament.Box;
import com.google.android.filament.Camera;
import com.google.android.filament.Engine;
import com.google.android.filament.IndexBuffer;
import com.google.android.filament.IndirectLight;
import com.google.android.filament.Material;
import com.google.android.filament.MaterialInstance;
import com.google.android.filament.RenderTarget;
import com.google.android.filament.RenderableManager;
import com.google.android.filament.Renderer;
import com.google.android.filament.Scene;
import com.google.android.filament.Skybox;
import com.google.android.filament.Texture;
import com.google.android.filament.TextureSampler;
import com.google.android.filament.VertexBuffer;
import com.google.android.filament.View;
import com.google.android.filament.Viewport;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.function.Consumer;

final class NativeSceneWheelBlur {
    static final int SIZE = 128;
    static final float MARGIN = 1.06f;

    static final class Target {
        final int[] entities;
        final float radius;
        final float x;
        final float y;
        final float z;
        final float axleX;
        final float axleY;
        final float axleZ;

        Target(int[] entities, float radius, float x, float y, float z, float axleX, float axleY, float axleZ) {
            this.entities = entities;
            this.radius = radius;
            this.x = x;
            this.y = y;
            this.z = z;
            this.axleX = axleX;
            this.axleY = axleY;
            this.axleZ = axleZ;
        }
    }

    private final Engine engine;
    private final Scene scene;
    private final Scene neutralScene;
    private final Camera camera;
    private final Skybox background;
    private final int cameraEntity;
    private final CapturePass litPass;
    private final CapturePass neutralPass;
    private final Texture neutralReflections;
    private final IndirectLight neutralLight;
    private Material sprite;
    private VertexBuffer spriteVertices;
    private IndexBuffer spriteIndices;
    private final TextureSampler sampler = new TextureSampler(TextureSampler.MagFilter.LINEAR);

    static final class Readback {
        final ByteBuffer lit = ByteBuffer.allocateDirect(SIZE * SIZE * 4);
        final ByteBuffer neutral = ByteBuffer.allocateDirect(SIZE * SIZE * 4);
        private final Consumer<Readback> complete;
        private int pending = 2;

        Readback(Consumer<Readback> complete) {
            this.complete = complete;
        }

        void read(Renderer renderer, RenderTarget target, ByteBuffer pixels, Handler handler) {
            Texture.PixelBufferDescriptor buffer = new Texture.PixelBufferDescriptor(
                    pixels, Texture.Format.RGBA, Texture.Type.UBYTE);
            buffer.setCallback(handler, () -> {
                if (--pending == 0) complete.accept(this);
            });
            renderer.readPixels(target, 0, 0, SIZE, SIZE, buffer);
        }
    }

    private static final class CapturePass {
        final View view;
        final Texture color;
        final Texture depth;
        final RenderTarget target;

        CapturePass(Engine engine, Scene scene, Camera camera, String name) {
            view = engine.createView();
            view.setName(name);
            view.setScene(scene);
            view.setCamera(camera);
            view.setViewport(new Viewport(0, 0, SIZE, SIZE));
            view.setBlendMode(View.BlendMode.TRANSLUCENT);
            view.setShadowingEnabled(false);
            view.setAntiAliasing(View.AntiAliasing.NONE);
            view.setDithering(View.Dithering.NONE);

            color = new Texture.Builder().width(SIZE).height(SIZE).levels(1)
                    .format(Texture.InternalFormat.RGBA8).usage(Texture.Usage.COLOR_ATTACHMENT | Texture.Usage.BLIT_SRC)
                    .build(engine);
            depth = new Texture.Builder().width(SIZE).height(SIZE).levels(1)
                    .format(Texture.InternalFormat.DEPTH24).usage(Texture.Usage.DEPTH_ATTACHMENT).build(engine);
            target = new RenderTarget.Builder().texture(RenderTarget.AttachmentPoint.COLOR, color)
                    .texture(RenderTarget.AttachmentPoint.DEPTH, depth).build(engine);
            view.setRenderTarget(target);
        }

        void release(Engine engine) {
            view.setRenderTarget(null);
            engine.destroyView(view);
            engine.destroyRenderTarget(target);
            engine.destroyTexture(depth);
            engine.destroyTexture(color);
        }
    }

    NativeSceneWheelBlur(Engine engine, int sunEntity) {
        this.engine = engine;
        scene = engine.createScene();
        scene.addEntity(sunEntity);
        // Use a reserved background color if a driver forces opaque alpha on offscreen output.
        background = new Skybox.Builder().color(1, 0, 1, 0).build(engine);
        scene.setSkybox(background);

        cameraEntity = engine.getEntityManager().create();
        camera = engine.createCamera(cameraEntity);
        litPass = new CapturePass(engine, scene, camera, "Wheel blur under scene lighting");

        // A direction-independent white environment preserves glTF albedo maps, tint and coverage.
        neutralReflections = new Texture.Builder().width(1).height(1).levels(1)
                .sampler(Texture.Sampler.SAMPLER_CUBEMAP).format(Texture.InternalFormat.RGBA8).build(engine);
        ByteBuffer white = ByteBuffer.allocateDirect(24);
        while (white.hasRemaining()) white.put((byte) 255);
        white.flip();
        neutralReflections.setImage(engine, 0,
                new Texture.PixelBufferDescriptor(white, Texture.Format.RGBA, Texture.Type.UBYTE),
                new int[]{0, 4, 8, 12, 16, 20});
        neutralLight = new IndirectLight.Builder().reflections(neutralReflections)
                .irradiance(1, new float[]{1f, 1f, 1f}).intensity(32_000f).build(engine);
        neutralScene = engine.createScene();
        neutralScene.setSkybox(background);
        neutralScene.setIndirectLight(neutralLight);
        neutralPass = new CapturePass(engine, neutralScene, camera, "Wheel blur under neutral lighting");
    }

    void capture(Renderer renderer, Target rim, IndirectLight ambient, float exposure, Handler handler,
            Consumer<Readback> complete) {
        double radius = rim.radius * MARGIN;
        double reach = Math.max(1.0, 6.0 * radius);
        camera.setProjection(Camera.Projection.ORTHO, -radius, radius, -radius, radius, 0.025, reach * 2);
        camera.lookAt(rim.x + rim.axleX * reach, rim.y + rim.axleY * reach, rim.z + rim.axleZ * reach,
                rim.x, rim.y, rim.z, 0, 1, 0);
        camera.setExposure(16f, 1 / 125f, 100f * exposure);
        scene.setIndirectLight(ambient);
        scene.addEntities(rim.entities);
        neutralScene.addEntities(rim.entities);
        try {
            Readback pair = new Readback(complete);
            renderer.render(litPass.view);
            pair.read(renderer, litPass.target, pair.lit, handler);
            renderer.render(neutralPass.view);
            pair.read(renderer, neutralPass.target, pair.neutral, handler);
        } finally {
            neutralScene.removeEntities(rim.entities);
            scene.removeEntities(rim.entities);
            scene.setIndirectLight(null);
        }
    }

    void prepareSprite(AssetManager assets, NativeSceneGeometry geometry) throws IOException {
        if (sprite != null) return;
        try (InputStream input = assets.open("materials/wheel-shutter.filamat")) {
            ByteBuffer data = NativeSceneAssets.readImported(input);
            sprite = new Material.Builder().payload(data, data.remaining()).build(engine);
        }
        spriteVertices = geometry.vertices(4);
        ByteBuffer points = ByteBuffer.allocateDirect(4 * NativeSceneGeometry.VERTEX_STRIDE).order(ByteOrder.nativeOrder());
        NativeSceneGeometry.vertex(points, -.5f, -.5f, 0, 0, 1, 1);
        NativeSceneGeometry.vertex(points, .5f, -.5f, 0, 1, 1, 1);
        NativeSceneGeometry.vertex(points, .5f, .5f, 0, 1, 0, 1);
        NativeSceneGeometry.vertex(points, -.5f, .5f, 0, 0, 0, 1);
        points.flip();
        spriteVertices.setBufferAt(engine, 0, points);
        spriteIndices = new IndexBuffer.Builder().indexCount(6).bufferType(IndexBuffer.Builder.IndexType.USHORT).build(engine);
        ByteBuffer order = ByteBuffer.allocateDirect(6 * NativeSceneGeometry.INDEX_BYTES).order(ByteOrder.nativeOrder());
        order.asShortBuffer().put(new short[]{0, 1, 2, 2, 3, 0});
        spriteIndices.setBuffer(engine, order);
    }

    NativeSceneGeometry.Quad sprite(Texture sharp, Texture baked, Texture light) {
        MaterialInstance material = sprite.createInstance();
        material.setParameter("sharpRim", sharp, sampler);
        material.setParameter("bakedRim", baked, sampler);
        material.setParameter("rimLight", light == null ? baked : light, sampler);
        int entity = engine.getEntityManager().create();
        new RenderableManager.Builder(1)
                .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, spriteVertices, spriteIndices)
                .boundingBox(new Box(0, 0, 0, .5f, .5f, .005f))
                .castShadows(false).receiveShadows(false).material(0, material).build(engine, entity);
        return new NativeSceneGeometry.Quad(entity, material);
    }

    static boolean hideHub(boolean hiddenSpokes, float shutterMix) {
        return hiddenSpokes && shutterMix < .5f;
    }

    static float lightHandedness(float normalDotAxle) {
        // The quad's V coordinate increases downwards.
        return normalDotAxle < 0 ? 1f : -1f;
    }

    void release() {
        if (spriteIndices != null) engine.destroyIndexBuffer(spriteIndices);
        if (spriteVertices != null) engine.destroyVertexBuffer(spriteVertices);
        if (sprite != null) engine.destroyMaterial(sprite);
        neutralPass.release(engine);
        litPass.release(engine);
        engine.destroyCameraComponent(cameraEntity);
        engine.getEntityManager().destroy(cameraEntity);
        scene.setSkybox(null);
        neutralScene.setSkybox(null);
        neutralScene.setIndirectLight(null);
        engine.destroyScene(neutralScene);
        engine.destroyScene(scene);
        engine.destroySkybox(background);
        engine.destroyIndirectLight(neutralLight);
        engine.destroyTexture(neutralReflections);
    }
}
