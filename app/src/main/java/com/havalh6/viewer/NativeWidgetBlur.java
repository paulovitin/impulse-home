package com.havalh6.viewer;

/** Wallpaper worker only. Three three-tap passes at 194/1920 scale approximate a 14px blur. */
final class NativeWidgetBlur {
    private NativeWidgetBlur() {}

    static void apply(int[] pixels, int width, int height) {
        int[] temp = new int[pixels.length];
        for (int pass = 0; pass < 3; pass++) {
            filter(pixels, temp, width, height, 1, width);
            filter(temp, pixels, height, width, width, 1);
        }
        for (int i = 0; i < pixels.length; i++) {
            int value = pixels[i];
            int r = value >> 16 & 255, g = value >> 8 & 255, b = value & 255;
            int luma = (54 * r + 183 * g + 19 * b + 128) >> 8;
            pixels[i] = (value & 0xff000000) | vivid(r, luma) << 16 | vivid(g, luma) << 8 | vivid(b, luma);
        }
    }

    private static int vivid(int channel, int luma) {
        return Math.max(0, Math.min(255, channel + Math.round(.18f * (channel - luma))));
    }

    private static void filter(int[] src, int[] dst, int length, int lines, int step, int stride) {
        for (int line = 0; line < lines; line++) {
            int start = line * stride;
            int previous = src[start], current = previous;
            for (int i = 0; i < length; i++) {
                int next = i + 1 < length ? src[start + (i + 1) * step] : current;
                dst[start + i * step] = avg(previous, current, next, 24) << 24
                        | avg(previous, current, next, 16) << 16
                        | avg(previous, current, next, 8) << 8 | avg(previous, current, next, 0);
                previous = current;
                current = next;
            }
        }
    }

    private static int avg(int a, int b, int c, int shift) {
        return ((a >>> shift & 255) + (b >>> shift & 255) + (c >>> shift & 255) + 1) / 3;
    }
}
