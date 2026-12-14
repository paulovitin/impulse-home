package com.havalh6.viewer;

/** Pack artwork coordinates shared by the power card and popup. */
final class NativePanelPowerPack {
    static final int MODULES = 10;
    private static final int ROWS = MODULES / 2;
    final float cx, labelY, captionY, labelSize, captionSize, cellWidth, cellHeight;
    final float[] cellX = new float[MODULES], cellY = new float[MODULES];
    final float left, right, top, bottom, band;
    final boolean labelPlate;

    NativePanelPowerPack(float[] battery) {
        float x = battery[0], y = battery[1], w = battery[2], h = battery[3];
        labelPlate = w < 110;
        float inset = w * (labelPlate ? .1f : .13f);
        float labelHeight = labelPlate ? 0 : Math.max(44, Math.min(70, h * .24f));
        left = x + inset;
        right = x + w - inset;
        top = y + (labelPlate ? h * .1f : labelHeight);
        bottom = y + h - (labelPlate ? h * .1f : h * .06f);
        band = (bottom - top) * .45f;
        float gapX = labelPlate ? 3 : 6, gapY = labelPlate ? 2.5f : 4;
        cellWidth = (w - inset * 2 - gapX) / 2;
        cellHeight = (bottom - top - gapY * (ROWS - 1)) / ROWS;
        for (int i = 0; i < MODULES; i++) {
            cellX[i] = x + inset + i % 2 * (cellWidth + gapX);
            cellY[i] = bottom - (i / 2 + 1) * cellHeight - i / 2 * gapY;
        }
        cx = x + w * .5f;
        labelY = labelPlate ? y - 25 : y + labelHeight * .42f;
        captionY = labelPlate ? y - 11 : y + labelHeight * .8f;
        labelSize = labelPlate ? 17 : Math.max(18, Math.min(30, w * .17f));
        captionSize = labelPlate ? 6.5f : Math.max(7, Math.min(9.5f, w * .055f));
    }

    // CSS steps(n, end) applies separately between consecutive keyframes.
    private static float step(float progress, int count) {
        return (int)(progress * count) / (float)count;
    }

    float sweepTop(long timeMs) {
        float progress = step(NativeScenePowerMotion.phase(timeMs, 2400), 16);
        return bottom - (bottom - top + band) * progress;
    }

    static float pulse(long timeMs, int period, int steps) {
        float phase = NativeScenePowerMotion.phase(timeMs, period) * 2;
        return phase < 1 ? step(phase, steps) : 1 - step(phase - 1, steps);
    }

    static float boundaryGain(long timeMs) {
        return .3f + .7f * pulse(timeMs, 1600, 16);
    }

    /** Each highlight starts 110 ms after the previous module and fades before the next pass. */
    static float wave(long timeMs, int direction, int index, int edge) {
        if (index > edge || direction == 0) return 0;
        int rank = direction < 0 ? index : edge - index;
        long local = (timeMs + 1600 - 110L * rank) % 1600;
        if (local >= 512) return 0;
        return .5f * (local < 160 ? step(local / 160f, 16) : 1 - step((local - 160) / 352f, 16));
    }

    static String caption(boolean plugged, boolean generator, double soc) {
        if (plugged && soc >= 100) return "CARREGADA";
        return plugged || generator ? "CARREGANDO" : "BATERIA DE ALTA TENSÃO";
    }
}
