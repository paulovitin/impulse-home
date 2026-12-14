package com.havalh6.viewer;

import android.os.Handler;

import com.google.android.filament.Camera;
import com.google.android.filament.Engine;
import com.google.android.filament.IndexBuffer;
import com.google.android.filament.Material;
import com.google.android.filament.Renderer;
import com.google.android.filament.Scene;
import com.google.android.filament.VertexBuffer;
import com.google.android.filament.View;
import com.google.android.filament.Viewport;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Random;

/** Three depth-tested airflow trails. Wheel motion already requests the frames they use. */
final class NativeSceneWind {
    private static final int POINTS = 48;
    private static final int STRIDE = 5 * 4; // position and path coordinate
    private static final float[] RATE = {1f, 1.05f, .92f};
    private static final float[] BRIGHTNESS = {.95f, .95f, .75f};

    private final Engine engine;
    private final NativeSceneGeometry geometry;
    private final IndexBuffer indices;
    private final Material material, overlayMaterial;
    private final Scene outside;
    private final View overlay;
    private final Lane[] lanes = new Lane[3];
    private final Random random = new Random();
    private final NativeSceneWindSpline path = new NativeSceneWindSpline(POINTS);
    private boolean active;
    private NativeSceneModel fittedModel;
    private NativeSceneWindProfile fittedProfile;
    private float fittedSteer, fittedRide;

    private static final class Lane {
        final VertexBuffer vertices;
        final NativeSceneGeometry.Quad line, edge;
        final ByteBuffer data;
        final Runnable uploaded = () -> uploadPending = false;
        boolean uploadPending;
        boolean dirty = true;
        float lead, delay, entry, exit, bulge, height;

        Lane(VertexBuffer vertices, NativeSceneGeometry.Quad line, NativeSceneGeometry.Quad edge) {
            this.vertices = vertices;
            this.line = line;
            this.edge = edge;
            data = ByteBuffer.allocateDirect(POINTS * STRIDE).order(ByteOrder.nativeOrder());
        }
    }

    NativeSceneWind(Engine engine, NativeSceneGeometry geometry, Camera camera, ByteBuffer program, ByteBuffer edge) {
        this.engine = engine;
        this.geometry = geometry;
        material = new Material.Builder().payload(program, program.remaining()).build(engine);
        overlayMaterial = new Material.Builder().payload(edge, edge.remaining()).build(engine);
        outside = engine.createScene();
        overlay = engine.createView();
        overlay.setName("Airflow outside vehicle");
        overlay.setScene(outside);
        overlay.setCamera(camera);
        overlay.setPostProcessingEnabled(false);
        overlay.setShadowingEnabled(false);
        indices = new IndexBuffer.Builder().indexCount(2 * (POINTS - 1))
                .bufferType(IndexBuffer.Builder.IndexType.USHORT).build(engine);
        ByteBuffer segments = ByteBuffer.allocateDirect((POINTS - 1) * 4).order(ByteOrder.nativeOrder());
        for (short i = 0; i < POINTS - 1; i++) segments.putShort(i).putShort((short) (i + 1));
        segments.flip();
        indices.setBuffer(engine, segments);
        for (int i = 0; i < lanes.length; i++) {
            VertexBuffer vertices = new VertexBuffer.Builder().vertexCount(POINTS).bufferCount(1)
                    .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, STRIDE)
                    .attribute(VertexBuffer.VertexAttribute.UV0, 0, VertexBuffer.AttributeType.FLOAT2, 12, STRIDE)
                    .build(engine);
            Lane lane = new Lane(vertices, geometry.windLine(vertices, indices, material.createInstance()),
                    geometry.windLine(vertices, indices, overlayMaterial.createInstance()));
            lanes[i] = lane;
            lane.delay = (1 - random.nextFloat()) * 2.5f;
        }
    }

    static boolean enabled(float kmh) { return Math.abs(kmh) >= 40; }

    void update(NativeSceneModel model, NativeSceneWindProfile profile, float kmh, boolean reverse, float steer, float rideMm,
                float frameSeconds, Handler handler) {
        if (!enabled(kmh)) {
            if (active) {
                active = false;
                for (Lane lane : lanes) geometry.visible(lane.line, false);
            }
            return;
        }
        // Use the renderer interval even on the first frame back above the threshold.
        float dt = Math.min(.10f, frameSeconds);
        active = true;
        if (model != fittedModel || profile != fittedProfile || Math.abs(steer - fittedSteer) >= .5f || rideMm != fittedRide) {
            if (model != fittedModel || profile != fittedProfile) {
                for (Lane lane : lanes) geometry.visible(lane.line, false);
            }
            fittedModel = model;
            fittedProfile = profile;
            fittedSteer = steer;
            fittedRide = rideMm;
            for (Lane lane : lanes) lane.dirty = true;
        }
        float gain = brightness(kmh);
        for (int i = 0; i < lanes.length; i++) {
            Lane lane = lanes[i];
            int side = side(i);
            if (side == 0 && profile == null) continue;
            if (lane.delay > 0) {
                lane.delay -= dt;
                if (lane.delay > 0) continue;
                lane.lead = reverse ? 1 : 0;
                randomize(lane, side);
            }
            lane.lead = advance(lane.lead, reverse, travel(kmh, i, dt));
            if (lane.lead >= 1f || lane.lead < 0) {
                lane.lead = reverse ? 0 : 1;
                lane.delay = .7f + random.nextFloat() * 2.1f;
                geometry.visible(lane.line, false);
                continue;
            }
            if (lane.dirty && !lane.uploadPending) uploadPath(lane, side, model, handler);
            lane.line.material.setParameter("motion", lane.lead, reverse ? -1f : 1f, gain * BRIGHTNESS[i]);
            lane.edge.material.setParameter("motion", lane.lead, reverse ? -1f : 1f, gain * BRIGHTNESS[i]);
            geometry.visible(lane.line, !lane.dirty || lane.line.visible);
        }
    }

    // Color grading premultiplies by coverage. Restore only the uncovered portion
    // after the main view, sharing its line buffers. The car retains the depth-tested pass.
    void composite(Renderer renderer, Viewport viewport) {
        if (!active) return;
        boolean any = false;
        for (Lane lane : lanes) {
            if (lane.line.visible != lane.edge.visible) {
                lane.edge.visible = lane.line.visible;
                if (lane.edge.visible) outside.addEntity(lane.edge.entity);
                else outside.removeEntity(lane.edge.entity);
            }
            any |= lane.edge.visible;
        }
        if (any) {
            if (overlay.getViewport() != viewport) overlay.setViewport(viewport);
            renderer.render(overlay);
        }
    }

    static float advance(float lead, boolean reverse, float distance) {
        return reverse ? lead - distance : lead + distance;
    }

    static float brightness(float kmh) {
        return Math.min(1f, .35f + (Math.abs(kmh) - 40) / 18f) * .82f * 1.35f;
    }

    static float roofEnd(float sample) {
        return sample < .5f ? -.05f - sample * .30f : .05f + (sample - .5f) * .30f;
    }

    private static int side(int lane) { return lane < 2 ? lane * 2 - 1 : 0; }

    private void randomize(Lane lane, int side) {
        lane.entry = side == 0 ? roofEnd(random.nextFloat()) : side * (.52f + random.nextFloat() * .12f);
        lane.exit = side == 0 ? roofEnd(random.nextFloat()) : side * (.30f + random.nextFloat() * .16f);
        lane.bulge = .95f + random.nextFloat() * .15f;
        lane.height = (random.nextFloat() * 2 - 1) * .06f;
        lane.dirty = true;
    }

    private void uploadPath(Lane lane, int side, NativeSceneModel model, Handler handler) {
        NativeSceneGeometry.Bounds bounds = model.bounds;
        float ride = fittedRide * model.unitsPerMeter * .001f;
        float steerBend = (float) Math.sin(Math.toRadians(fittedSteer));
        for (int i = 0; i < NativeSceneWindSpline.CONTROLS; i++) {
            float t = i / (float) (NativeSceneWindSpline.CONTROLS - 1);
            float x = bounds.x() - (.72f - 1.70f * t) * bounds.width();
            float z = bounds.z() + lateral(t, side, lane.entry, lane.exit, lane.bulge, steerBend) * bounds.depth();
            float y = pathHeight(t, side, lane.height, x, model.ground, bounds.height(), bounds.width(), fittedProfile);
            path.set(i, x, y + ride, z);
        }
        path.sample();
        lane.data.clear();
        for (int i = 0; i < POINTS; i++) {
            float t = i / (float) (POINTS - 1);
            int vertex = i * 3;
            lane.data.putFloat(path.points[vertex]).putFloat(path.points[vertex + 1])
                    .putFloat(path.points[vertex + 2]).putFloat(t).putFloat(0);
        }
        lane.data.flip();
        lane.dirty = false;
        lane.uploadPending = true;
        lane.vertices.setBufferAt(engine, 0, lane.data, 0, lane.data.remaining(), handler, lane.uploaded);
    }

    static float travel(float kmh, int lane, float seconds) {
        return Math.abs(kmh) / 40f * .55f * RATE[lane] * seconds;
    }

    static float lateral(float t, int side, float entry, float exit, float bulge, float steerBend) {
        float ahead = 1 - smooth(0, .13f, t);
        float behind = smooth(.72f, 1f, t);
        float x = 2 * (.72f - 1.70f * t);
        float flank = side * .60f * bulge * (1 + .1f * Math.max(0, 1 - x * x));
        return entry * ahead + exit * behind + flank * Math.max(0, 1 - ahead - behind)
                - steerBend * .70f * smooth(.74f, 1, t);
    }

    static float height(float t, int side, float offset) {
        float x = 2 * (.72f - 1.70f * t);
        if (side != 0) return .46f + .05f * Math.max(0, 1 - x * x) + offset;
        // Aerodynamic lead above the measured silhouette, including the open ends.
        return .50f + (.18f * smooth(1.35f, 1.0f, x) + .32f * smooth(1f, .15f, x))
                * smooth(-.90f, -.50f, x);
    }

    static float pathHeight(float t, int side, float offset, float x, float ground, float height,
                            float length, NativeSceneWindProfile profile) {
        float arc = ground + height * height(t, side, offset);
        return side == 0 ? Math.max(arc, profile.heightAt(x, ground, height, length)) : arc;
    }

    private static float smooth(float from, float to, float value) {
        float t = Math.min(1, Math.max(0, (value - from) / (to - from)));
        return t * t * (3 - 2 * t);
    }

    int hide() {
        int visible = 0;
        for (int i = 0; i < lanes.length; i++) {
            NativeSceneGeometry.Quad line = lanes[i].line;
            if (line != null && line.visible) visible |= 1 << i;
            geometry.visible(line, false);
        }
        return visible;
    }

    void restore(int visible) {
        for (int i = 0; i < lanes.length; i++) geometry.visible(lanes[i].line, (visible & 1 << i) != 0);
    }

    void release() {
        engine.destroyView(overlay);
        engine.destroyScene(outside);
        for (Lane lane : lanes) {
            geometry.destroy(lane.line);
            lane.edge.visible = false;
            geometry.destroy(lane.edge);
            engine.destroyVertexBuffer(lane.vertices);
        }
        engine.destroyIndexBuffer(indices);
        engine.destroyMaterial(material);
        engine.destroyMaterial(overlayMaterial);
    }
}
