package com.havalh6.viewer;

/** Geometry of the exposed upper face in the bundled powertrain model, in metres. */
final class NativeScenePowerCell {
    static final float WIDTH_SCALE = .97f;
    static final float LENGTH_SCALE = 1.10f;
    static final float EDGE_MARGIN = .001f;

    private final float halfWidth;
    private final float topY;
    private final float halfLength;
    private final float topHalfLength;

    private NativeScenePowerCell(float halfWidth, float topY, float halfLength, float topHalfLength) {
        this.halfWidth = halfWidth;
        this.topY = topY;
        this.halfLength = halfLength;
        this.topHalfLength = topHalfLength;
    }

    static NativeScenePowerCell forPack(String pack) {
        switch (pack) {
            case "phev34": return new NativeScenePowerCell(.639f, .062075f, .105f, .0825f);
            case "phev19": return new NativeScenePowerCell(.589f, .056f, .086f, .0635f);
            case "hev": return new NativeScenePowerCell(.399f, .058025f, .04592f, .03326666f);
            default: return null;
        }
    }

    boolean matches(float[] center, float[] extent) {
        return near(center[0], 0f) && near(center[1], 0f) && near(center[2], 0f)
                && near(extent[0], halfWidth) && near(extent[1], topY) && near(extent[2], halfLength);
    }

    private static boolean near(float actual, float expected) {
        return Math.abs(actual - expected) < .0005f;
    }

    float[] shaderShape() {
        float fill = (halfLength - EDGE_MARGIN) / topHalfLength - 1f;
        return new float[] {halfWidth, topY, halfLength, fill};
    }
}
