package com.havalh6.viewer;

import android.graphics.Bitmap;
import android.os.Handler;

import com.google.android.filament.Camera;
import com.google.android.filament.Engine;
import com.google.android.filament.RenderTarget;
import com.google.android.filament.Renderer;
import com.google.android.filament.Scene;
import com.google.android.filament.Texture;
import com.google.android.filament.View;
import com.google.android.filament.Viewport;

import java.nio.ByteBuffer;
import java.util.function.Consumer;

final class NativeSceneCameraThumbnail {
    static final int SIZE = 160;

    private final Engine engine;
    private final int cameraEntity;
    private final Camera camera;
    private final View view;
    private final Texture color;
    private final Texture depth;
    private final RenderTarget target;

    NativeSceneCameraThumbnail(Engine engine, Scene scene) {
        this.engine = engine;
        cameraEntity = engine.getEntityManager().create();
        camera = engine.createCamera(cameraEntity);
        view = engine.createView();
        view.setName("Camera slot thumbnail");
        view.setScene(scene);
        view.setCamera(camera);
        view.setViewport(new Viewport(0, 0, SIZE, SIZE));
        view.setBlendMode(View.BlendMode.TRANSLUCENT);
        view.setAntiAliasing(View.AntiAliasing.FXAA);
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

    void capture(Renderer renderer, NativeSceneCameraPose pose, NativeSceneGeometry.Bounds box,
            double distance, double centerY, float fov, float exposure, Handler handler, Consumer<ByteBuffer> complete) {
        double yaw = Math.toRadians(pose.azimuth);
        double pitch = Math.toRadians(pose.elevation);
        double reach = distance * Math.cos(pitch);
        camera.setProjection(fov, 1, 0.03, Math.max(70, 5 * distance), Camera.Fov.VERTICAL);
        camera.lookAt(box.x() - Math.cos(yaw) * reach, centerY + Math.sin(pitch) * distance,
                box.z() + Math.sin(yaw) * reach, box.x(), centerY, box.z(), 0, 1, 0);
        camera.setExposure(16f, 1 / 125f, 100f * exposure);
        renderer.render(view);
        ByteBuffer pixels = ByteBuffer.allocateDirect(SIZE * SIZE * 4);
        Texture.PixelBufferDescriptor data = new Texture.PixelBufferDescriptor(
                pixels, Texture.Format.RGBA, Texture.Type.UBYTE);
        data.setCallback(handler, () -> complete.accept(pixels));
        renderer.readPixels(target, 0, 0, SIZE, SIZE, data);
    }

    static Bitmap bitmap(ByteBuffer rgba) {
        int[] pixels = uprightPixels(rgba, SIZE, SIZE);
        return pixels == null ? null : Bitmap.createBitmap(pixels, SIZE, SIZE, Bitmap.Config.ARGB_8888);
    }

    static int[] uprightPixels(ByteBuffer rgba, int width, int height) {
        return uprightPixels(rgba, width, height, false);
    }

    static int[] uprightPixels(ByteBuffer rgba, int width, int height, boolean independentChannels) {
        int[] pixels = new int[width * height];
        boolean nonempty = false;
        for (int y = 0; y < height; y++) {
            // Filament's readPixels already converts GL rows to a top-left origin.
            int row = y * width * 4;
            for (int x = 0; x < width; x++) {
                int index = row + x * 4;
                int alpha = rgba.get(index + 3) & 255;
                // The battery diagnostic stores the halo in G independently of core coverage in A.
                if (alpha == 0 && !independentChannels) continue;
                pixels[y * width + x] = alpha << 24
                        | (rgba.get(index) & 255) << 16
                        | (rgba.get(index + 1) & 255) << 8
                        | rgba.get(index + 2) & 255;
                nonempty |= independentChannels ? pixels[y * width + x] != 0 : alpha > 8;
            }
        }
        return nonempty ? pixels : null;
    }

    void release() {
        view.setRenderTarget(null);
        engine.destroyView(view);
        engine.destroyCameraComponent(cameraEntity);
        engine.getEntityManager().destroy(cameraEntity);
        engine.destroyRenderTarget(target);
        engine.destroyTexture(depth);
        engine.destroyTexture(color);
    }
}
