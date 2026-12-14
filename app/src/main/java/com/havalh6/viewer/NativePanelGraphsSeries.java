package com.havalh6.viewer;

import java.util.Arrays;

/** Plot math shared by the preview and recorded series. */
final class NativePanelGraphsSeries {
    private NativePanelGraphsSeries() {}

    static final int KPI_WINDOW = 180_000;

    static int window(int first) { return first == 0 ? 20_000 : KPI_WINDOW; }

    private static int interval(int metric) { return metric == 0 ? 125 : 250; }

    static int plotSlots(int first, int second) {
        int step = second < 0 ? interval(first) : Math.min(interval(first), interval(second));
        // Include both endpoints and room to extend the last sample to the right edge.
        return window(first) / step + 2;
    }

    /** Power can be Y2 on a three-minute plot even though its own Y1 window is shorter. */
    static class History {
        final long[][] times;
        final float[][] values;
        final long[] lastAt;
        final int[] count;
        private final int[] next;

        History(int metrics) {
            times = new long[metrics][];
            values = new float[metrics][];
            lastAt = new long[metrics];
            count = new int[metrics];
            next = new int[metrics];
            for (int i = 0; i < metrics; i++) {
                int slots = KPI_WINDOW / interval(i) + 1;
                times[i] = new long[slots];
                values[i] = new float[slots];
            }
        }

        final void record(int metric, long now, float value) {
            int capacity = times[metric].length;
            int slot = next[metric];
            if (count[metric] > 0 && now - lastAt[metric] < interval(metric)) {
                values[metric][(slot + capacity - 1) % capacity] = value;
                return;
            }
            lastAt[metric] = now;
            times[metric][slot] = now;
            values[metric][slot] = value;
            next[metric] = (slot + 1) % capacity;
            count[metric] = Math.min(capacity, count[metric] + 1);
        }

        final int index(int metric, int offset) {
            int capacity = times[metric].length;
            return (next[metric] + capacity - count[metric] + offset) % capacity;
        }
    }

    static boolean simulated(boolean demoEnabled, boolean hasTelemetry) { return demoEnabled && !hasTelemetry; }

    static float demo(int metric, long elapsed) {
        double shortWave = Math.sin(elapsed / 420d), longWave = Math.sin(elapsed / 1180d);
        switch (metric) {
            case 0: return (float) (shortWave * 36 + longWave * 16);
            case 1: return (float) (16 + shortWave * 8);
            case 2: return (float) (14 + longWave * 5);
            case 3: return (float) (18 + longWave * 3);
            case 4: return (float) (12.4 + shortWave * 1.6);
            case 5: return (float) (11.8 + longWave * .8);
            case 6: return (float) (17 + shortWave * 2);
            case 7: return (float) (13.1 + longWave * 1.1);
            default: return Float.NaN;
        }
    }

    /** Clip both tangent handles inside the two adjacent readings. */
    static float endpoint(float at, float other, float tangent) {
        return Math.max(Math.min(at, other), Math.min(Math.max(at, other), at + tangent));
    }

    static float curveY(float start, float c1, float c2, float end, float t) {
        float u = 1 - t;
        return u*u*u*start + 3*u*u*t*c1 + 3*u*t*t*c2 + t*t*t*end;
    }

    static final class Bins {
        private final float[] sums = new float[256];
        private final short[] counts = new short[sums.length];
        int count;

        void reset(int target) {
            count = Math.max(1, Math.min(target, sums.length));
            Arrays.fill(sums, 0, count, 0);
            Arrays.fill(counts, 0, count, (short) 0);
        }

        void add(float position, float value) {
            if (!(position >= 0 && position <= 1) || !Float.isFinite(value)) return;
            int bin = Math.min(count - 1, (int) (position * count));
            sums[bin] += value;
            counts[bin]++;
        }

        float mean(int bin) { return counts[bin] == 0 ? Float.NaN : sums[bin] / counts[bin]; }
    }
}
