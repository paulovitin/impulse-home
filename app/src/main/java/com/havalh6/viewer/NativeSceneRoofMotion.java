package com.havalh6.viewer;

final class NativeSceneRoofMotion {
    private static final float VENT = 0.25f;

    // A narrow strip still covers the rear edge until travel reaches 100%.
    static float curtainWidth(float closedWidth, float level) {
        return closedWidth * (1f - NativeSceneState.clamp(level,0f,1f));
    }

    static void apply(boolean gt, float level, float travel, float[] transform) {
        float open = NativeSceneState.clamp(level, 0, gt ? 0.75f : 1f);
        float slide = Math.max(0, open - VENT) / (1 - VENT);
        float lift = Math.min(open / VENT, 1);
        transform[12] += slide * travel;
        transform[13] += gt ? 0.01f * lift + 0.024f * slide : 0.015f * lift;
        if (slide == 0) return;

        // The GT asset exports the roof rotated 90° about X, so its local Y
        // and the HEV's local Z are the lateral axes of their respective lids.
        float angle = (gt ? -0.08f : 0.08f) * slide;
        float cosine = (float) Math.cos(angle);
        float sine = (float) Math.sin(angle);
        int rotatedColumn = gt ? 8 : 4;
        if (gt) sine = -sine;
        for (int i = 0; i < 4; i++) {
            float x = transform[i];
            float other = transform[rotatedColumn + i];
            transform[i] = x * cosine + other * sine;
            transform[rotatedColumn + i] = other * cosine - x * sine;
        }
    }
}
