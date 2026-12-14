package com.havalh6.viewer;

final class NativeSceneCameraPose {
    static final int FRAME_VALUES = 10;
    static final float WEB_RAIL_LIFT = .1168f;
    static final float MIN_ELEVATION = (float) Math.toDegrees(.035);
    static final float MAX_ELEVATION = 90f - (float) Math.toDegrees(1e-6);
    final float azimuth;
    final float elevation;
    final float zoom;
    final float panX;
    final float panY;
    final float frameFov;
    final float frameX;
    final float frameY;
    final float frameDistance;
    final boolean frameOrthographic;
    final double webRadius;

    NativeSceneCameraPose(float azimuth, float elevation, float zoom, float panX, float panY) {
        this(azimuth, elevation, zoom, panX, panY, 0, 0, 0, 0, false, 0);
    }

    private NativeSceneCameraPose(float azimuth, float elevation, float zoom, float panX, float panY,
            float frameFov, float frameX, float frameY, float frameDistance, boolean frameOrthographic,
            double webRadius) {
        this.azimuth = azimuth % 360f;
        this.elevation = NativeSceneState.clamp(elevation, MIN_ELEVATION, MAX_ELEVATION);
        // Zoom is fit distance / projection distance, not the projection
        // distance in body lengths. Allow orthographic pinches from .01 to
        // 100 body lengths even when the fit is several body lengths away.
        this.zoom = NativeSceneState.clamp(zoom, .001f, 4096f);
        this.panX = NativeSceneState.clamp(panX, -0.5f, 0.5f);
        this.panY = NativeSceneState.clamp(panY, -.75f, .75f);
        this.frameFov = frameFov;
        this.frameX = frameX;
        this.frameY = frameY;
        this.frameDistance = frameDistance;
        this.frameOrthographic = frameOrthographic;
        this.webRadius = webRadius;
    }

    String encode() {
        String pose = azimuth + "," + elevation + "," + zoom + "," + panX + "," + panY;
        if (!hasFrame()) return pose;
        return pose + "," + frameFov + "," + frameX + "," + frameY + "," + frameDistance
                + "," + (frameOrthographic ? "1" : "0");
    }

    boolean hasFrame() {
        return frameDistance > 0;
    }

    /** Seed the render thread's orbit origin without publishing a displayed frame. */
    void seedFrame(float[] frame) {
        frame[0] = azimuth;
        frame[1] = elevation;
        frame[2] = zoom;
        frame[3] = panX;
        frame[4] = panY;
        frame[5] = frameFov;
        frame[6] = frameX;
        frame[7] = frameY;
        frame[8] = frameDistance;
        frame[9] = frameOrthographic ? 1 : 0;
    }

    static NativeSceneCameraPose decode(String encoded) {
        if (encoded == null || encoded.length() > 240) return null;
        String[] parts = encoded.split(",", -1);
        if (parts.length != 5 && parts.length != FRAME_VALUES) return null;
        float[] values = new float[parts.length];
        for (int i = 0; i < values.length; i++) {
            try {
                values[i] = Float.parseFloat(parts[i]);
            } catch (NumberFormatException invalid) {
                return null;
            }
            if (!Float.isFinite(values[i])) return null;
        }
        return parts.length == 5
                ? new NativeSceneCameraPose(values[0], values[1], values[2], values[3], values[4])
                : fromFrame(values);
    }

    static NativeSceneCameraPose fromFrame(float[] values) {
        if (values == null || values.length != FRAME_VALUES) return null;
        for (float value : values) if (!Float.isFinite(value)) return null;
        if (!(values[5] >= 15 && values[5] <= 60)
                || !(values[6] >= -1 && values[6] <= 2) || !(values[7] >= -1 && values[7] <= 2)
                || !(values[8] > 0.01f && values[8] < 5000)
                || values[9] != 0 && values[9] != 1) return null;
        return new NativeSceneCameraPose(values[0], values[1], values[2], values[3], values[4],
                values[5], values[6], values[7], values[8], values[9] == 1f, 0);
    }

    static NativeSceneCameraPose fromLegacy(float f, float r, float y, float px, float py) {
        if (!Float.isFinite(f) || !Float.isFinite(r) || !Float.isFinite(y)) return null;
        double horizontal = Math.hypot(f, r);
        double distance = Math.hypot(horizontal, y);
        if (distance < 0.01) return null;
        float azimuth = (float) Math.toDegrees(Math.atan2(r, f));
        float elevation = (float) Math.toDegrees(Math.atan2(y, horizontal));
        // Preserve the normalized offset for legacy diagnostics. Convert the world radius
        // and the vertical film shift against the actual viewport when applying a preset.
        return new NativeSceneCameraPose(azimuth, elevation, (float) (1 / distance),
                -px, WEB_RAIL_LIFT - py, 0, 0, 0, 0, false, distance);
    }
}
