package com.havalh6.viewer;

import java.util.Random;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class DockIconProbeTest {
    private static final int N = DockIconProbe.SIZE;

    @Test public void thresholdAndEmptyForeground() {
        int[] pixels = new int[N * N];
        pixels[0] = 0x10ffffff;
        assertEquals(1f, DockIconProbe.fraction(pixels), 0f);
        pixels[pixels.length - 1] = 0x11000000;
        assertEquals(1f / N, DockIconProbe.fraction(pixels), 0f);
    }

    @Test public void sparseAndDenseForegroundsMatchOriginalScanExactly() {
        Random random = new Random(35);
        int[] pixels = new int[N * N];
        for (int n = 0; n < 300; n++) {
            java.util.Arrays.fill(pixels, 0);
            int width = 1 + random.nextInt(N), height = 1 + random.nextInt(N);
            int x0 = random.nextInt(N - width + 1), y0 = random.nextInt(N - height + 1);
            for (int i = 0; i < (n % 2 == 0 ? 5 : width * height); i++) {
                int x = x0 + random.nextInt(width), y = y0 + random.nextInt(height);
                pixels[y * N + x] = random.nextInt();
            }
            int x1 = N, x2 = -1, y1 = N, y2 = -1;
            for (int y = 0; y < N; y++) {
                for (int x = 0; x < N; x++) {
                    if ((pixels[y * N + x] >>> 24) > 16) {
                        x1 = Math.min(x1, x);
                        x2 = Math.max(x2, x);
                        y1 = Math.min(y1, y);
                        y2 = Math.max(y2, y);
                    }
                }
            }
            float expected = x2 < x1 ? 1f : Math.max((x2-x1+1)/(float)N, (y2-y1+1)/(float)N);
            assertEquals(expected, DockIconProbe.fraction(pixels), 0f);
        }
    }
}
