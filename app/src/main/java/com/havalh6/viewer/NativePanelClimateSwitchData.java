package com.havalh6.viewer;

final class NativePanelClimateSwitchData {
    static final int DURATION_MS = 150;
    static final int WIDTH = 44, HEIGHT = 26, THUMB_SIZE = 20, THUMB_TRAVEL = 18;

    private NativePanelClimateSwitchData() {}

    static boolean checked(boolean available, boolean running, boolean preference) {
        return available && running && preference;
    }

    static int track(boolean night, int accent, float position) {
        int idle = night ? 0x33ffffff : 0x29182a38;
        float idleWeight = (1f - position) * (idle >>> 24);
        float activeWeight = position * (accent >>> 24);
        float alpha = idleWeight + activeWeight;
        if (alpha == 0f) return 0;
        return Math.round(alpha) << 24
                | channel(idle >> 16, accent >> 16, idleWeight, activeWeight, alpha) << 16
                | channel(idle >> 8, accent >> 8, idleWeight, activeWeight, alpha) << 8
                | channel(idle, accent, idleWeight, activeWeight, alpha);
    }

    private static int channel(int idle, int active, float idleWeight, float activeWeight, float alpha) {
        return Math.round(((idle & 255) * idleWeight + (active & 255) * activeWeight) / alpha);
    }
}
