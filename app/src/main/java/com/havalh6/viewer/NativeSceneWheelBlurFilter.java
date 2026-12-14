package com.havalh6.viewer;

import java.nio.ByteBuffer;

final class NativeSceneWheelBlurFilter {
    private static final int SAMPLES = 21;
    private static final int NEUTRAL_RATIO = 64;
    private static final float[] LINEAR = new float[256];

    static {
        for (int i = 0; i < LINEAR.length; i++) {
            float value = i / 255f;
            LINEAR[i] = value <= 0.04045f ? value / 12.92f : (float) Math.pow((value + 0.055f) / 1.055f, 2.4);
        }
    }

    private NativeSceneWheelBlurFilter() {}

    static final class Capture {
        final ByteBuffer sharp;
        final ByteBuffer baked;
        final ByteBuffer light;
        final float baseGain;

        Capture(ByteBuffer sharp, ByteBuffer baked, ByteBuffer light, float baseGain) {
            this.sharp = sharp;
            this.baked = baked;
            this.light = light;
            this.baseGain = baseGain;
        }
    }

    static Capture prepare(ByteBuffer lit, ByteBuffer neutral, int size, float repeatRadians) {
        int[] source = decode(lit, size);
        if (source == null) return null;
        int limit = size * size * 4;
        ByteBuffer baked = smear(source, size, repeatRadians, limit);
        int[] flat = decode(neutral, size);
        float gain = flat == null ? 0f : matchLevels(source, flat);
        if (gain == 0f) return new Capture(sharp(source, limit), baked, null, 1f);

        ByteBuffer flatBaked = smear(flat, size, repeatRadians, limit);
        ByteBuffer light = ByteBuffer.allocateDirect(limit);
        for (int i = 0; i < limit; i += 4) {
            float litCoverage = (baked.get(i + 3) & 255) / 255f;
            float flatCoverage = (flatBaked.get(i + 3) & 255) / 255f;
            for (int channel = 0; channel < 3; channel++) {
                float litPremultiplied = LINEAR[baked.get(i + channel) & 255] * litCoverage;
                float flatPremultiplied = LINEAR[flatBaked.get(i + channel) & 255] * flatCoverage;
                // Form the ratio of the two filtered images. Filtering a ratio biases the highlights.
                int packed = Math.round(NEUTRAL_RATIO * litPremultiplied
                        / Math.max(1f / 255, flatPremultiplied * gain));
                light.put((byte) (litCoverage < .02f || flatCoverage < .02f ? NEUTRAL_RATIO : Math.min(255, packed)));
            }
            light.put((byte) 255);
        }
        light.flip();
        return new Capture(sharp(flat, limit), flatBaked, light, gain);
    }

    private static int[] decode(ByteBuffer rgba, int size) {
        int limit = size * size * 4;
        if (size < 4 || rgba == null || rgba.remaining() < limit) return null;
        int base = rgba.position();
        int[] source = new int[size * size];
        int background = pixel(rgba, base);
        boolean alphaMatchesBackground = (background >>> 24) < 32;
        int coverage = 0;
        for (int i = 0; i < source.length; i++) {
            int color = pixel(rgba, base + i * 4);
            if (!alphaMatchesBackground && nearColor(color, background)) continue;
            int a = color >>> 24;
            if (a == 0) continue;
            source[i] = color;
            if (a > 64) coverage++;
        }
        return coverage < source.length / 20 || coverage > source.length * 0.86f ? null : source;
    }

    private static float matchLevels(int[] lit, int[] flat) {
        float litLevel = 0f;
        float flatLevel = 0f;
        int covered = 0;
        int differences = 0;
        for (int i = 0; i < lit.length; i++) {
            boolean litCovered = (lit[i] >>> 24) >= 128;
            boolean flatCovered = (flat[i] >>> 24) >= 128;
            if (litCovered != flatCovered) differences++;
            if (!litCovered || !flatCovered) continue;
            covered++;
            litLevel += LINEAR[(lit[i] >>> 16) & 255] + LINEAR[(lit[i] >>> 8) & 255] + LINEAR[lit[i] & 255];
            flatLevel += LINEAR[(flat[i] >>> 16) & 255] + LINEAR[(flat[i] >>> 8) & 255] + LINEAR[flat[i] & 255];
        }
        if (covered == 0 || differences > covered * .05f || flatLevel < covered / 255f) return 0f;
        return Math.max(.05f, Math.min(4f, litLevel / flatLevel));
    }

    private static ByteBuffer sharp(int[] source, int limit) {
        // Preserve the capture's row order. Filament already orients readPixels on OpenGL.
        ByteBuffer sharp = ByteBuffer.allocateDirect(limit);
        for (int color : source) {
            int coverage = color >>> 24;
            sharp.put(shutterChannel((color >>> 16) & 255, coverage))
                    .put(shutterChannel((color >>> 8) & 255, coverage))
                    .put(shutterChannel(color & 255, coverage))
                    .put((byte) coverage);
        }
        sharp.flip();
        return sharp;
    }

    private static byte shutterChannel(int channel, int coverage) {
        if (coverage == 0) return 0;
        if (coverage == 255) return (byte) channel;
        // The GPU decodes sRGB before filtering. Store linear premultiplied color in that encoding
        // so bilinear interpolation scales edge color by coverage only once.
        float linear = LINEAR[unpremultiply(channel, coverage) & 255] * (coverage / 255f);
        double encoded = linear <= 0.0031308 ? 12.92 * linear : 1.055 * Math.pow(linear, 1.0 / 2.4) - 0.055;
        return (byte) Math.round(encoded * 255);
    }

    private static ByteBuffer smear(int[] source, int size, float repeatRadians, int limit) {
        double arc = Math.max(0.35, Math.min(Math.PI / 3, repeatRadians * 0.8));
        float[] cosine = new float[SAMPLES];
        float[] sine = new float[SAMPLES];
        int[] weights = new int[SAMPLES];
        int total = 0;
        for (int i = 0; i < SAMPLES; i++) {
            double t = i / (SAMPLES - 1.0) - 0.5;
            cosine[i] = (float) Math.cos(arc * t);
            sine[i] = (float) Math.sin(arc * t);
            weights[i] = (int) (16 - 24 * Math.abs(t));
            total += weights[i];
        }

        float middle = (size - 1) / 2f;
        ByteBuffer pixels = ByteBuffer.allocateDirect(limit);
        for (int y = 0; y < size; y++) {
            float dy = y - middle;
            for (int x = 0; x < size; x++) {
                float dx = x - middle;
                int a = 0;
                int red = 0;
                int green = 0;
                int blue = 0;
                for (int i = 0; i < SAMPLES; i++) {
                    int sx = Math.round(middle + dx * cosine[i] - dy * sine[i]);
                    int sy = Math.round(middle + dx * sine[i] + dy * cosine[i]);
                    if (sx < 0 || sy < 0 || sx >= size || sy >= size) continue;
                    int color = source[sy * size + sx];
                    int weight = weights[i];
                    a += (color >>> 24) * weight;
                    // Composite in premultiplied space, then upload straight-alpha texels.
                    red += ((color >>> 16) & 255) * weight;
                    green += ((color >>> 8) & 255) * weight;
                    blue += (color & 255) * weight;
                }
                putStraight(pixels, red, green, blue, a, total);
            }
        }
        pixels.flip();
        return pixels;
    }

    private static void putStraight(ByteBuffer pixels, int red, int green, int blue, int alpha, int total) {
        pixels.put(unpremultiply(red, alpha)).put(unpremultiply(green, alpha))
                .put(unpremultiply(blue, alpha)).put((byte) ((alpha + total / 2) / total));
    }

    private static int pixel(ByteBuffer rgba, int bytes) {
        return (rgba.get(bytes + 3) & 255) << 24 | (rgba.get(bytes) & 255) << 16
                | (rgba.get(bytes + 1) & 255) << 8 | rgba.get(bytes + 2) & 255;
    }

    private static boolean nearColor(int color, int key) {
        return Math.abs(((color >>> 16) & 255) - ((key >>> 16) & 255)) <= 3
                && Math.abs(((color >>> 8) & 255) - ((key >>> 8) & 255)) <= 3
                && Math.abs((color & 255) - (key & 255)) <= 3;
    }

    private static byte unpremultiply(int sum, int alpha) {
        return alpha == 0 ? 0 : (byte) Math.min(255, (sum * 255 + alpha / 2) / alpha);
    }
}
