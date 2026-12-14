package com.havalh6.viewer;

import com.google.android.filament.Engine;
import com.google.android.filament.Texture;

/** Lighting confined to the ground, derived from the same visible bits as the lamp lenses. */
final class NativeSceneSignalPools {
    private enum Tone {
        BEAM(208, 228, 255, .56f, 3.4f),
        AMBER(255, 137, 37, .38f, 3.1f),
        POSITION(255, 232, 192, .15f, 3.5f),
        BRAKE(221, 20, 0, .45f, 3.1f),
        FOG_FRONT(228, 238, 255, .29f, 3.6f),
        FOG_REAR(255, 0, 0, .45f, 3.6f),
        REVERSE(255, 255, 255, .49f, 3.4f);

        final int red, green, blue;
        final float alpha, falloff;

        Tone(int red, int green, int blue, float alpha, float falloff) {
            this.red = red;
            this.green = green;
            this.blue = blue;
            this.alpha = alpha;
            this.falloff = falloff;
        }
    }

    // x and z describe a footprint relative to vehicle length and width.
    enum Emitter {
        LOW_LEFT(NativeSceneState.LOW, Tone.BEAM, -.88f, .31f, .74f, .88f, 3.5f, .64f),
        LOW_RIGHT(NativeSceneState.LOW, Tone.BEAM, -.88f, -.31f, .74f, .88f, -3.5f, .64f),
        HIGH_LEFT(NativeSceneState.HIGH, Tone.BEAM, -1.16f, .25f, 1.02f, .65f, 1.5f, .86f),
        HIGH_RIGHT(NativeSceneState.HIGH, Tone.BEAM, -1.16f, -.25f, 1.02f, .65f, -1.5f, .86f),
        FRONT_FOG(NativeSceneState.FOG_FRONT, Tone.FOG_FRONT, -.55f, 0, .48f, 1.28f, 0, 1f),
        // One rear footprint at the Web rig's two relative intensities.
        TAIL(NativeSceneState.POSITION_REAR, .75f * .04f / .055f),
        BRAKE(NativeSceneState.BRAKE, .75f),
        REAR_FOG(NativeSceneState.FOG_REAR, Tone.FOG_REAR, .54f, 0, .40f, .84f, 0, .84f),
        REVERSE(NativeSceneState.REVERSE, Tone.REVERSE, .68f, 0, .82f, .92f, 0, 1f),
        FRONT_POSITION(NativeSceneState.POSITION, Tone.POSITION, -.50f, 0, .4f, 1.23f, 0, 1f),
        FRONT_LEFT(NativeSceneState.LEFT, Tone.AMBER, -.50f, .44f, .34f, .80f, 10f, 1f),
        FRONT_RIGHT(NativeSceneState.RIGHT, Tone.AMBER, -.50f, -.44f, .34f, .80f, 10f, 1f),
        REAR_LEFT(NativeSceneState.LEFT, Tone.AMBER, .50f, .44f, .34f, .80f, -10f, 1f),
        REAR_RIGHT(NativeSceneState.RIGHT, Tone.AMBER, .50f, -.44f, .34f, .80f, -10f, 1f);

        final int flag;
        final Tone tone;
        final float x, z, length, width, yaw, opacity;

        Emitter(int flag, float opacity) {
            this(flag, Tone.BRAKE, .56f, 0, .52f, 1.14f, 0, opacity);
        }

        Emitter(int flag, Tone tone, float x, float z, float length, float width, float yaw, float opacity) {
            this.flag = flag;
            this.tone = tone;
            this.x = x;
            this.z = z;
            this.length = length;
            this.width = width;
            this.yaw = yaw;
            this.opacity = opacity;
        }

        boolean enabled(int lights) {
            return (lights & flag) != 0;
        }
    }

    private static final Emitter[] EMITTERS = Emitter.values();
    static final int MASK = NativeSceneState.LOW | NativeSceneState.HIGH | NativeSceneState.FOG_FRONT
            | NativeSceneState.POSITION_REAR | NativeSceneState.BRAKE | NativeSceneState.FOG_REAR
            | NativeSceneState.REVERSE | NativeSceneState.LEFT | NativeSceneState.RIGHT | NativeSceneState.POSITION;
    private final Engine engine;
    private final NativeSceneGeometry geometry;
    private final NativeSceneGeometry.Quad[] pools = new NativeSceneGeometry.Quad[EMITTERS.length];
    private final Texture[] textures = new Texture[Tone.values().length];
    private NativeSceneModel model;

    NativeSceneSignalPools(Engine engine, NativeSceneGeometry geometry) {
        this.engine = engine;
        this.geometry = geometry;
    }

    static int groundLights(int lights) {
        // Braking keeps the rear strip lit on the car but replaces its dim reflection.
        return (lights & NativeSceneState.BRAKE) != 0 ? lights & ~NativeSceneState.POSITION_REAR : lights;
    }

    void update(NativeSceneModel model, int lights) {
        lights = groundLights(lights);
        boolean changedModel = model != this.model;
        this.model = model;
        NativeSceneGeometry.Bounds box = model.bounds;
        for (int i = 0; i < pools.length; i++) {
            Emitter emitter = EMITTERS[i];
            boolean show = emitter.enabled(lights);
            NativeSceneGeometry.Quad pool = pools[i];
            boolean place = changedModel || pool == null;
            if (pool == null && show) {
                Tone tone = emitter.tone;
                int index = tone.ordinal();
                if (textures[index] == null) {
                    textures[index] = geometry.gradient(tone.red, tone.green, tone.blue, tone.alpha, tone.falloff);
                }
                pool = geometry.quad(emitter.name(), textures[index], true);
                pools[i] = pool;
                if (pool != null) pool.material.setParameter("baseColorFactor", 1f, 1f, 1f, emitter.opacity);
            }
            if (place && pool != null) {
                geometry.place(pool, box.x() + box.width() * emitter.x, model.ground - .002f + i * .00002f,
                        box.z() + box.depth() * emitter.z, box.width() * emitter.length, box.depth() * emitter.width,
                        -90f, emitter.yaw, 0);
            }
            geometry.visible(pool, show);
        }
    }

    int hide() {
        int visible = 0;
        for (int i = 0; i < pools.length; i++) {
            if (pools[i] != null && pools[i].visible) visible |= 1 << i;
            geometry.visible(pools[i], false);
        }
        return visible;
    }

    void restore(int visible) {
        for (int i = 0; i < pools.length; i++) geometry.visible(pools[i], (visible & (1 << i)) != 0);
    }

    void release() {
        for (NativeSceneGeometry.Quad pool : pools) geometry.destroy(pool);
        for (Texture texture : textures) if (texture != null) engine.destroyTexture(texture);
    }
}
