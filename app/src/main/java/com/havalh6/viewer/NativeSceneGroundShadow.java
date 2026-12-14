package com.havalh6.viewer;

import org.json.JSONObject;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;

final class NativeSceneGroundShadow {
    static final int SIZE = 128;
    static final float LENGTH_SCALE = 1.56f;
    static final float WIDTH_SCALE = 2.08f;
    private static final float AXLE = 0.59f / LENGTH_SCALE;
    private static final float TRACK = 0.83f / WIDTH_SCALE;
    static final NativeSceneGroundShadow DEFAULT = new NativeSceneGroundShadow(1.2f, 4f, 0.7f);

    final float gain;
    final float soft;
    final float contact;

    private NativeSceneGroundShadow(float gain, float soft, float contact) {
        this.gain = gain;
        this.soft = soft;
        this.contact = contact;
    }

    static NativeSceneGroundShadow decode(JSONObject options) {
        if (options == null) return DEFAULT;
        return new NativeSceneGroundShadow(read(options, "gain", DEFAULT.gain, 0.4f, 2f),
                read(options, "soft", DEFAULT.soft, 0.25f, 4f),
                read(options, "contact", DEFAULT.contact, 0f, 1.5f));
    }

    private static float read(JSONObject options, String key, float fallback, float min, float max) {
        double value = options.optDouble(key, fallback);
        return Double.isFinite(value) ? (float) Math.max(min, Math.min(max, value)) : fallback;
    }

    boolean matches(NativeSceneGroundShadow other) {
        return gain == other.gain && soft == other.soft && contact == other.contact;
    }

    /** Filtered coverage in increasing softness, then single pieces and the four doors together. */
    static final class Profile {
        static final int PANELS = 5;
        static final int TILES = PANELS + 2;
        private static final int AREA = SIZE * SIZE;
        private static final int TILE = AREA * 4;
        private static final float[] SOFTNESS = {.25f, 1f, 2f, 3f, 4f};
        private final byte[] layers;
        final boolean animated;
        final boolean hasOpenings;

        Profile(InputStream source) throws IOException {
            this(source, true);
        }

        // The first ten planes are enough for a closed car. The remaining data
        // can stay in the APK until an opening actually moves.
        Profile(InputStream source, boolean includeOpenings) throws IOException {
            DataInputStream data = new DataInputStream(source);
            int magic = data.readInt(), version = data.readInt();
            if (magic != 0x49475244 || (version != 1 && version != 2)
                    || data.readInt() != SIZE || data.readInt() != SOFTNESS.length)
                throw new IOException("Unsupported ground profile");
            hasOpenings = version == 2;
            animated = hasOpenings && includeOpenings;
            layers = new byte[(AREA * 2 + (animated ? (TILES - 1) * TILE : 0)) * SOFTNESS.length];
            data.readFully(layers);
        }

        ByteBuffer pixels(NativeSceneGroundShadow options) {
            return pixels(options, false);
        }

        ByteBuffer pixels(NativeSceneGroundShadow options, boolean atlas) {
            int hi = 1;
            while (hi < SOFTNESS.length - 1 && SOFTNESS[hi] < options.soft) hi++;
            float weight = (options.soft - SOFTNESS[hi-1]) / (SOFTNESS[hi] - SOFTNESS[hi-1]);
            int a = (hi-1) * AREA * 2, b = hi * AREA * 2;
            if (atlas) {
                if (!animated) throw new IllegalStateException("No moving ground layers");
                ByteBuffer pixels = ByteBuffer.allocateDirect(TILE * TILES);
                for (int i = 0; i < AREA; i++) {
                    int sun = Math.round(mix(a+i, b+i, weight));
                    int ao = Math.round(mix(a+AREA+i, b+AREA+i, weight));
                    pixels.putInt((sun << 24) | (ao << 16));
                }
                for (int panel = 0; panel < TILES - 1; panel++) {
                    int offset = AREA * 2 * SOFTNESS.length + (panel * SOFTNESS.length + hi - 1) * TILE;
                    if (weight == 0f || weight == 1f) {
                        pixels.put(layers, weight == 0f ? offset : offset + TILE, TILE);
                    } else {
                        for (int i = 0; i < TILE; i++)
                            pixels.put((byte) Math.round(mix(offset+i, offset+TILE+i, weight)));
                    }
                }
                pixels.flip();
                return pixels;
            }
            float gain = options.gain / 255f;
            ByteBuffer pixels = ByteBuffer.allocateDirect(AREA * 4);
            for (int i = 0; i < AREA; i++) {
                float sun = Math.min(1, mix(a+i, b+i, weight) * gain);
                float ao = Math.min(1, mix(a+AREA+i, b+AREA+i, weight) * gain * options.contact);
                // One transparent black quad, equivalent to two source-over layers.
                pixels.putInt(Math.round(255f * (sun + (1f - sun) * ao)));
            }
            pixels.flip();
            return pixels;
        }

        private float mix(int a, int b, float weight) {
            int low = layers[a] & 255;
            return low + ((layers[b] & 255) - low) * weight;
        }
    }

    ByteBuffer pixels() {
        ByteBuffer pixels = ByteBuffer.allocateDirect(SIZE * SIZE * 4);
        for (int y = 0; y < SIZE; y++) {
            float v = 2f * (y + 0.5f) / SIZE - 1f;
            for (int x = 0; x < SIZE; x++) {
                float u = 2f * (x + 0.5f) / SIZE - 1f;
                pixels.put((byte) 0).put((byte) 0).put((byte) 0);
                pixels.put((byte) Math.round(255f * opacity(u, v)));
            }
        }
        pixels.flip();
        return pixels;
    }

    float opacity(float u, float v) {
        // A rounded footprint keeps the corners of the chassis in shade. The
        // contact patches stay at the axles when the texture extends past the body.
        float uu = u * u, vv = v * v;
        float radius = Math.max(0, 1f - .46f * (uu + vv) - .54f * (uu * uu + vv * vv));
        float penumbra = .92f * (float) Math.pow(radius, .3f + soft * .4f);
        float patchWidth = .055f + .014f * soft;
        float du = (Math.abs(u) - AXLE) / patchWidth;
        float dv = (Math.abs(v) - TRACK) / patchWidth;
        float patches = .5f * contact * (float) Math.exp(-(du * du + dv * dv));
        return Math.min(1f, (penumbra + patches * (1f - penumbra)) * gain / DEFAULT.gain);
    }

    static float floorX(float x, float height) {
        return x - 0.0513f * height;
    }

    static float floorZ(float z, float height) {
        return z + 0.0513f * height;
    }

    float openingScale(float height) {
        return 0.91f + 0.10f * Math.max(0f, height) * soft;
    }

    float openingOpacity(float level) {
        return NativeSceneState.clamp((level - 0.03f) / 0.97f, 0f, 1f)
                * (0.16f + 0.13f * contact) * gain / DEFAULT.gain;
    }
}
