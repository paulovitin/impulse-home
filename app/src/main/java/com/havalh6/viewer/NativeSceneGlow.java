package com.havalh6.viewer;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.os.Handler;

import com.google.android.filament.Box;
import com.google.android.filament.Camera;
import com.google.android.filament.Engine;
import com.google.android.filament.IndexBuffer;
import com.google.android.filament.Material;
import com.google.android.filament.MaterialInstance;
import com.google.android.filament.RenderTarget;
import com.google.android.filament.RenderableManager;
import com.google.android.filament.Renderer;
import com.google.android.filament.Scene;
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

/** Depth-tested, cached post-processing for either exterior lights or the X-ray battery. */
final class NativeSceneGlow {
    static final int BATTERY = -1;
    private final Engine engine;
    private final Camera camera;
    private final NativeGlowCache cache = new NativeGlowCache();
    private final TextureSampler linear = new TextureSampler(TextureSampler.MinFilter.LINEAR,
            TextureSampler.MagFilter.LINEAR,TextureSampler.WrapMode.CLAMP_TO_EDGE);
    private NativeLampMask mask;
    private NativeCellMask cells;
    private Scene solids, filter, overlay;
    private View maskView, filterView, overlayView;
    private Texture color, depth, streak;
    private RenderTarget maskTarget, streakTarget;
    private Material maskMaterial, filterMaterial, blitMaterial;
    private MaterialInstance black, white, kernel, blit;
    private VertexBuffer vertices;
    private IndexBuffer indices;
    private int filterEntity, overlayEntity;
    private int[] entities;
    private int width, height, bufferWidth, bufferHeight, logicalWidth;
    private boolean visible;
    private int revision;

    private NativeSceneGlow(Engine engine, Camera camera) {
        this.engine = engine;
        this.camera = camera;
    }

    static NativeSceneGlow create(Engine engine, Camera camera, AssetManager assets, boolean battery) throws IOException {
        NativeSceneGlow effect = new NativeSceneGlow(engine,camera);
        try {
            effect.build(assets,battery);
            return effect;
        } catch (IOException | RuntimeException failure) {
            effect.release();
            throw failure;
        }
    }

    private Material read(AssetManager assets,String name) throws IOException {
        try (InputStream input = assets.open("materials/lamp-"+name+".filamat")) {
            ByteBuffer data = NativeSceneAssets.readImported(input);
            return new Material.Builder().payload(data,data.remaining()).build(engine);
        }
    }

    private void build(AssetManager assets,boolean battery) throws IOException {
        maskMaterial = read(assets,"mask");
        black = maskMaterial.createInstance();
        black.setParameter("level",0f);
        if (battery) {
            cells = new NativeCellMask(engine,maskMaterial,black);
        } else {
            white = maskMaterial.createInstance();
            white.setParameter("level",1f);
            mask = new NativeLampMask(engine,black,white);
        }
        filterMaterial = read(assets,battery ? "cell" : "streak");
        kernel = filterMaterial.createInstance();
        blitMaterial = read(assets,battery ? "cell-blit" : "blit");
        blit = blitMaterial.createInstance();

        // One oversized triangle avoids a seam between the two halves of a screen quad.
        vertices = new VertexBuffer.Builder().bufferCount(1).vertexCount(3)
                .attribute(VertexBuffer.VertexAttribute.POSITION,0,VertexBuffer.AttributeType.FLOAT3,0,12)
                .build(engine);
        ByteBuffer points = ByteBuffer.allocateDirect(36).order(ByteOrder.nativeOrder());
        points.asFloatBuffer().put(new float[]{-1,-1,0, 3,-1,0, -1,3,0});
        vertices.setBufferAt(engine,0,points);
        indices = new IndexBuffer.Builder().indexCount(3).bufferType(IndexBuffer.Builder.IndexType.USHORT)
                .build(engine);
        ByteBuffer order = ByteBuffer.allocateDirect(6).order(ByteOrder.nativeOrder());
        order.asShortBuffer().put(new short[]{0,1,2});
        indices.setBuffer(engine,order);
        solids = engine.createScene();
        filter = engine.createScene();
        overlay = engine.createScene();
        filterEntity = triangle(filter,kernel);
        overlayEntity = triangle(overlay,blit);
        maskView = pass("Glow occlusion",solids);
        filterView = pass(battery ? "Battery glow" : "Lamp streak",filter);
        overlayView = pass("Additive glow",overlay);
    }

    private int triangle(Scene scene,MaterialInstance material) {
        int entity = engine.getEntityManager().create();
        new RenderableManager.Builder(1).geometry(0,RenderableManager.PrimitiveType.TRIANGLES,vertices,indices)
                .boundingBox(new Box(0,0,0,1,1,1)).culling(false)
                .castShadows(false).receiveShadows(false).material(0,material).build(engine,entity);
        scene.addEntity(entity);
        return entity;
    }

    private View pass(String name,Scene scene) {
        View view = engine.createView();
        view.setName(name);
        view.setScene(scene);
        view.setCamera(camera);
        view.setPostProcessingEnabled(false);
        view.setShadowingEnabled(false);
        return view;
    }

    private Texture texture(Texture.InternalFormat format,int usage) {
        return new Texture.Builder().width(width).height(height).levels(1)
                .format(format).usage(usage).build(engine);
    }

    void resize(int w,int h,int layoutWidth) {
        boolean rebuildTargets = bufferWidth != w || bufferHeight != h;
        if (!rebuildTargets && (battery() || logicalWidth == layoutWidth)) return;
        if (rebuildTargets) resizeTargets(w,h);
        logicalWidth = layoutWidth;
        if (!battery()) kernel.setParameter("stepU",streakStepU(layoutWidth));
        invalidate();
    }

    static float streakStepU(int layoutWidth) {
        return 8f / Math.max(1, layoutWidth);
    }

    private void resizeTargets(int w,int h) {
        freeTargets();
        bufferWidth = w;
        bufferHeight = h;
        float scale = battery() ? .35f : .7f;
        width = Math.max(1,Math.round(w*scale));
        height = Math.max(1,Math.round(h*scale));
        int sampled = Texture.Usage.COLOR_ATTACHMENT | Texture.Usage.SAMPLEABLE;
        color = texture(Texture.InternalFormat.R8,sampled);
        depth = texture(Texture.InternalFormat.DEPTH24,Texture.Usage.DEPTH_ATTACHMENT);
        streak = texture(Texture.InternalFormat.RGBA8,sampled | Texture.Usage.BLIT_SRC);
        maskTarget = new RenderTarget.Builder().texture(RenderTarget.AttachmentPoint.COLOR,color)
                .texture(RenderTarget.AttachmentPoint.DEPTH,depth).build(engine);
        streakTarget = new RenderTarget.Builder().texture(RenderTarget.AttachmentPoint.COLOR,streak).build(engine);
        maskView.setRenderTarget(maskTarget);
        filterView.setRenderTarget(streakTarget);
        maskView.setViewport(new Viewport(0,0,width,height));
        filterView.setViewport(new Viewport(0,0,width,height));
        overlayView.setViewport(new Viewport(0,0,w,h));
        kernel.setParameter("mask",color,linear);
        kernel.setParameter("texel",1f/width,1f/height);
        blit.setParameter("streak",streak,linear);
    }

    void invalidate() {
        visible = false;
        cache.reset();
    }

    void forgetBindings() {
        if (battery()) return;
        invalidate();
        mask.invalidate();
        if (entities != null) {
            solids.removeEntities(entities);
            entities = null;
        }
    }

    boolean battery() { return cells != null; }

    private int streakMode = -1;

    void configureLamps(int flags, float centerZ) {
        mask.configure(flags,centerZ);
        int mode = (flags & NativeLampMask.LIGHT_FLAGS) == 0 ? 0 : 1;
        if (mode != streakMode) {
            kernel.setParameter("directional",(float)mode);
            streakMode = mode;
        }
    }

    void configureCells(NativeScenePowertrainFx fx,int[] powerEntities) {
        if (entities != powerEntities) {
            if (entities != null) solids.removeEntities(entities);
            entities = powerEntities;
            solids.addEntities(entities);
            invalidate();
        }
        if (cells.configure(fx,powerEntities)) cache.emissionChanged();
    }

    void prepare(Renderer renderer,NativeSceneModel model,int flags,float[] pose,
                 float[] openings,float ride,boolean moving) {
        if (battery()) {
            if (!cache.rebuild(flags,pose,openings,ride,moving)) return;
            visible = cells.hasEmitters();
            if (!visible) return;
            try {
                cells.begin();
                renderer.render(maskView);
            } finally {
                cells.end();
            }
            renderer.render(filterView);
            return;
        }
        if (revision != model.lampMaskRevision()) {
            revision = model.lampMaskRevision();
            invalidate();
        }
        if (!cache.rebuild(flags,pose,openings,ride,moving)) return;
        try {
            mask.begin(model,flags);
            visible = mask.hasEmitters();
            if (!visible) return;
            if (entities != mask.entities()) {
                if (entities != null) solids.removeEntities(entities);
                entities = mask.entities();
                solids.addEntities(entities);
            }
            renderer.render(maskView);
        } finally {
            mask.end();
        }
        renderer.render(filterView);
    }

    // The first pass on the swap chain already cleared and drew the main scene.
    void composite(Renderer renderer) {
        if (visible) renderer.render(overlayView);
    }

    /** Diagnostic readback for the Android test. Normal rendering never copies these pixels to CPU. */
    void capture(Renderer renderer,Handler handler,Consumer<Bitmap> callback) {
        if (!visible) {
            callback.accept(null);
            return;
        }
        int w = width, h = height;
        ByteBuffer data = ByteBuffer.allocateDirect(w*h*4);
        Texture.PixelBufferDescriptor descriptor = new Texture.PixelBufferDescriptor(data,Texture.Format.RGBA,Texture.Type.UBYTE);
        boolean batteryPass = battery();
        descriptor.setCallback(handler,() -> {
            int[] pixels = NativeSceneCameraThumbnail.uprightPixels(data,w,h,batteryPass);
            if (pixels == null) {
                callback.accept(null);
            } else if (batteryPass) {
                // The filter stores separate channels for halo and core coverage.
                Bitmap image = Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
                image.setPremultiplied(false);
                image.setPixels(pixels,0,w,0,0,w,h);
                callback.accept(image);
            } else {
                callback.accept(Bitmap.createBitmap(pixels,w,h,Bitmap.Config.ARGB_8888));
            }
        });
        renderer.readPixels(streakTarget,0,0,w,h,descriptor);
        engine.flushAndWait();
    }

    private void freeTargets() {
        if (maskTarget != null) {
            maskView.setRenderTarget(null);
            engine.destroyRenderTarget(maskTarget);
        }
        if (streakTarget != null) {
            filterView.setRenderTarget(null);
            engine.destroyRenderTarget(streakTarget);
        }
        if (color != null) engine.destroyTexture(color);
        if (depth != null) engine.destroyTexture(depth);
        if (streak != null) engine.destroyTexture(streak);
        maskTarget = streakTarget = null;
        color = depth = streak = null;
    }

    private void destroy(int entity) {
        if (entity == 0) return;
        engine.destroyEntity(entity);
        engine.getEntityManager().destroy(entity);
    }

    void release() {
        freeTargets();
        if (maskView != null) engine.destroyView(maskView);
        if (filterView != null) engine.destroyView(filterView);
        if (overlayView != null) engine.destroyView(overlayView);
        if (solids != null) engine.destroyScene(solids);
        if (filter != null) engine.destroyScene(filter);
        if (overlay != null) engine.destroyScene(overlay);
        destroy(filterEntity);
        destroy(overlayEntity);
        if (vertices != null) engine.destroyVertexBuffer(vertices);
        if (indices != null) engine.destroyIndexBuffer(indices);
        if (mask != null) mask.release();
        if (cells != null) cells.release();
        if (black != null) engine.destroyMaterialInstance(black);
        if (white != null) engine.destroyMaterialInstance(white);
        if (kernel != null) engine.destroyMaterialInstance(kernel);
        if (blit != null) engine.destroyMaterialInstance(blit);
        if (maskMaterial != null) engine.destroyMaterial(maskMaterial);
        if (filterMaterial != null) engine.destroyMaterial(filterMaterial);
        if (blitMaterial != null) engine.destroyMaterial(blitMaterial);
    }
}
