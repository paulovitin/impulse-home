package com.havalh6.viewer;

import android.graphics.Bitmap;

/** Only the 96px foreground probe is sampled. Never retain the icon or its bitmap. */
final class DockIconProbe {
    static final int SIZE = 96;
    private static final int[] pixels = new int[SIZE * SIZE];

    // The app catalog and the dock share this 36 KiB buffer.
    static synchronized float measure(Bitmap bitmap) {
        bitmap.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE);
        return fraction(pixels);
    }

    static float fraction(int[] argb) {
        int left = SIZE, top = SIZE, right = -1, bottom = -1;
        for (int y = 0; y < SIZE; y++) {
            int offset = y * SIZE;
            int x = 0;
            while (x < SIZE && (argb[offset + x] >>> 24) <= 16) x++;
            if (x == SIZE) continue;
            if (y < top) top = y;
            bottom = y;
            if (x < left) left = x;
            int last = SIZE - 1;
            while (last > x && (argb[offset + last] >>> 24) <= 16) last--;
            if (last > right) right = last;
        }
        return bottom < 0 ? 1f : (Math.max(right - left, bottom - top) + 1) / (float) SIZE;
    }

    private DockIconProbe() {}
}
