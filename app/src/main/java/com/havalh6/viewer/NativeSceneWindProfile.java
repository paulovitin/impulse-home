package com.havalh6.viewer;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;

/** A fixed-size, offline sample of a GLB's upper silhouette in model coordinates. */
final class NativeSceneWindProfile {
    private static final int MAGIC = 0x4957494e; // IWIN
    static final int BINS = 56;

    private final float start, end;
    private final float[] heights;

    private NativeSceneWindProfile(float start, float end, float[] heights) {
        this.start = start;
        this.end = end;
        this.heights = heights;
    }

    static NativeSceneWindProfile read(InputStream source) throws IOException {
        DataInputStream data = new DataInputStream(source);
        if (data.readInt() != MAGIC || data.readInt() != 1) throw new IOException("Invalid wind profile header");
        float start = data.readFloat(), end = data.readFloat();
        if (!Float.isFinite(start) || !Float.isFinite(end) || !(end > start)) throw new IOException("Invalid wind profile range");
        float[] heights = new float[BINS];
        for (int i = 0; i < heights.length; i++) {
            heights[i] = data.readFloat();
            if (!Float.isFinite(heights[i])) throw new IOException("Invalid wind profile sample");
        }
        if (data.read() != -1) throw new IOException("Unexpected wind profile data");
        return new NativeSceneWindProfile(start, end, heights);
    }

    float heightAt(float x, float ground, float height, float length) {
        float index = Math.max(0, Math.min(BINS - 1, (x - start) * (BINS - 1) / (end - start)));
        int lo = (int) index;
        int hi = Math.min(BINS - 1, lo + 1);
        float roof = heights[lo] + (heights[hi] - heights[lo]) * (index - lo);
        float beyond = Math.max(0, Math.max(start - x, x - end));
        float t = Math.min(1, beyond / (length * .4f));
        return roof + (ground + height * .42f - roof) * t * t * (3 - 2 * t);
    }
}
