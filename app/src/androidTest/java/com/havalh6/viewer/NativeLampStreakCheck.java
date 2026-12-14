package com.havalh6.viewer;

import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Differential checks for the screen-space lamp pass, independent of a particular vehicle trim. */
public final class NativeLampStreakCheck {
    private static final String TAG = "NativeLampStreak";
    private static final String[] LIGHTS = {"headlight", "highbeam", "position", "fogFront",
            "fogRear", "turnL", "turnR", "hazard", "brake", "reverse", "ready"};

    private NativeLampStreakCheck() {}

    public static void verify(Instrumentation runner, NativeHome home) throws InterruptedException {
        if (Looper.myLooper() == Looper.getMainLooper()) throw new IllegalStateException("Use instrumentation thread");
        checkClassifier();
        NativeSceneView scene = home.scene;
        AtomicReference<String> lastPose = new AtomicReference<>();
        runner.runOnMainSync(() -> lastPose.set(scene.lastFramePose()));
        try {
            runner.runOnMainSync(() -> {
                scene.setOrbit(false);
                scene.setCameraCycle(false);
                scene.setEventCamera(false);
                scene.setNightKeepDayLighting(false);
                for (String light : LIGHTS) scene.setLight(light, false);
                scene.setNight(true);
                scene.setCameraPreset("front");
            });
            SystemClock.sleep(1_500);
            view(runner, scene, "frente à noite", "headlight", "reverse");

            runner.runOnMainSync(() -> scene.setCameraPreset("rear"));
            SystemClock.sleep(1_500);
            view(runner, scene, "traseira à noite", "reverse", "headlight");

            runner.runOnMainSync(() -> scene.setNight(false));
            view(runner, scene, "traseira de dia", "reverse", "headlight");
        } finally {
            CountDownLatch restored = new CountDownLatch(1);
            runner.runOnMainSync(() -> {
                scene.setLampStreakEnabledForTest(true);
                for (String light : LIGHTS) scene.setLight(light, false);
                scene.setNight(false);
                // A bound reference puts a partial desugared Objects class in the test APK on API 28.
                if (lastPose.get() != null) scene.restorePose(lastPose.get(), () -> restored.countDown());
                else restored.countDown();
            });
            check(restored.await(4, TimeUnit.SECONDS), "A câmera não retornou antes da troca de modelo");
        }
    }

    private static void view(Instrumentation runner, NativeSceneView scene, String label,
                             String visibleLamp, String occludedLamp) {
        SystemClock.sleep(200);
        Pixels dark = frame(runner, scene);
        assertActive(runner, scene, false);
        // Keep the same emissive lens, bloom and floor lighting in the control frame.
        runner.runOnMainSync(() -> {
            scene.setLampStreakEnabledForTest(false);
            scene.setLight(visibleLamp, true);
        });
        SystemClock.sleep(500);
        assertActive(runner, scene, false);
        Pixels control = frame(runner, scene);
        runner.runOnMainSync(() -> scene.setLampStreakEnabledForTest(true));
        SystemClock.sleep(200);
        Pixels visibleMask = pixels(glowFrame(runner, scene), label + ": passagem da faixa ausente");
        SystemClock.sleep(500);
        Pixels visible = frame(runner, scene);
        Shape shape = new Shape(visibleMask, visible.w);
        Composite composite = new Composite(control, visible, visibleMask, shape);
        Log.i(TAG, label + ": " + shape + "; " + composite);
        android.os.Bundle result = new android.os.Bundle();
        result.putString("streak", label + " " + shape + " " + composite);
        runner.sendStatus(1, result);
        check(shape.streak(), label + ": a distribuição da luz não forma uma faixa horizontal: " + shape);
        check(composite.colored >= 4 && composite.candidates >= 8,
                label + ": a faixa não apareceu nos pixels da carroceria longe do núcleo: " + composite);

        runner.runOnMainSync(() -> {
            scene.setLight(visibleLamp, false);
            scene.setLight(occludedLamp, true);
        });
        SystemClock.sleep(200);
        Pixels indirect = frame(runner, scene);
        Pixels hidden = pixels(glowFrame(runner, scene), label + ": passagem ausente com a luz ocluída ativa");
        Shape occlusion = new Shape(hidden, indirect.w);
        int halo = colorGain(dark, indirect);
        Log.i(TAG, label + " oclusão: " + occlusion + "; pixels alterados no frame=" + halo);
        check(occlusion.peak <= 3 && !occlusion.streak(), label + ": a faixa atravessou a carroceria");
        runner.runOnMainSync(() -> scene.setLight(occludedLamp, false));
    }

    static void assertActive(Instrumentation runner, NativeSceneView scene, boolean expected) {
        Bitmap image = glowFrame(runner, scene);
        try {
            check((image != null) == expected, "Estado inesperado da faixa de luz, esperado ativo=" + expected);
        } finally {
            recycle(image);
        }
    }

    private static Pixels frame(Instrumentation runner, NativeSceneView scene) {
        AtomicReference<Bitmap> capture = new AtomicReference<>();
        for (int attempt = 0; attempt < 20 && capture.get() == null; attempt++) {
            // A one-row streak on the GT can fall between downsampled pixels.
            runner.runOnMainSync(() -> capture.set(scene.captureThumbnail(Integer.MAX_VALUE)));
            if (capture.get() == null) SystemClock.sleep(45);
        }
        return pixels(capture.get(), "A cena não apresentou um quadro estático");
    }

    static int batteryArea(Instrumentation runner, NativeSceneView scene) {
        Pixels image = pixels(glowFrame(runner,scene), "Missing battery glow");
        int area = 0, core = 0, haloOutsideCore = 0;
        for (int color : image.argb) {
            check(Color.red(color)==0 && Color.blue(color)==0, "Non-battery colors leaked into cell glow");
            int coverage = Color.alpha(color);
            check(coverage <= 115, "Battery core must preserve detail under the correction");
            if (coverage >= 4) core++;
            if (coverage < 4 && Color.green(color) >= 2) haloOutsideCore++;
            if (Color.green(color) >= 2) area++;
        }
        check(area > 0 && area < image.w*image.h/8, "Unexpected battery glow footprint " + area);
        check(core > 0 && core < area && haloOutsideCore > 0,
                "Battery glow must have a compact core correction and a wider green halo. Core "
                        + core + ", outside " + haloOutsideCore + ", total " + area);
        Log.i(TAG,"Battery glow " + area + " px, core " + core + " px at " + image.w + "x" + image.h);
        return area;
    }

    static Bitmap glowFrame(Instrumentation runner, NativeSceneView scene) {
        CountDownLatch ready = new CountDownLatch(1);
        AtomicReference<Bitmap> result = new AtomicReference<>();
        AtomicBoolean abandoned = new AtomicBoolean();
        runner.runOnMainSync(() -> scene.captureGlowPass(bitmap -> {
            result.set(bitmap);
            if (abandoned.get()) recycle(result.getAndSet(null));
            ready.countDown();
        }));
        boolean complete = false;
        try {
            complete = ready.await(4, TimeUnit.SECONDS);
            if (complete) return result.get();
            throw new AssertionError("A passagem da faixa não respondeu");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Captura interrompida", e);
        } finally {
            if (!complete) {
                abandoned.set(true);
                recycle(result.getAndSet(null));
            }
        }
    }

    private static void recycle(Bitmap bitmap) { if (bitmap != null) bitmap.recycle(); }

    private static Pixels pixels(Bitmap image, String error) {
        check(image != null, error);
        try {
            Pixels result = new Pixels(image.getWidth(), image.getHeight());
            image.getPixels(result.argb, 0, result.w, 0, 0, result.w, result.h);
            return result;
        } finally {
            image.recycle();
        }
    }

    private static int colorGain(Pixels before, Pixels after) {
        check(before.w == after.w && before.h == after.h, "As dimensões da cena mudaram durante a captura");
        int gain = 0;
        for (int i = 0; i < after.argb.length; i++) {
            if (blue(after.argb[i]) - blue(before.argb[i]) > 4) gain++;
        }
        return gain;
    }

    private static int blue(int pixel) { return Color.blue(pixel) * Color.alpha(pixel) / 255; }

    private static final class Pixels {
        final int w, h;
        final int[] argb;

        Pixels(int width, int height) {
            w = width;
            h = height;
            argb = new int[w * h];
        }
    }

    private static final class Shape {
        final int peak, threshold, horizontal, sampled, vertical, width;

        Shape(Pixels source) {
            this(source, source.w);
        }

        Shape(Pixels source, int screenWidth) {
            width = source.w;
            float stride = 8f * width / screenWidth;
            int lo = Math.max(1, (int) stride), hi = (int) Math.ceil(stride);
            int strongest = 0;
            for (int pixel : source.argb) strongest = Math.max(strongest, blue(pixel));
            peak = strongest;
            // A single bright sample contributes at most 255 * .04 * .55 = 5.61
            // blue levels. Exclude the white core and measure the colored wings.
            threshold = 2;
            int longestRow = 0, mostSamples = 0, longestCol = 0;
            int[] columns = new int[source.w];
            for (int y = 0; y < source.h; y++) {
                int contiguous = 0, samples = 0;
                // Eight display pixels span 5.6 texels at 70% resolution.
                // Count only blue pixels, and bridge a gap only when a
                // previous tap falls on the same row within rounding.
                int lastBlue = -hi;
                for (int x = 0; x < source.w; x++) {
                    int offset = y * source.w + x;
                    if (wing(source.argb[offset])) {
                        if (x > lastBlue + 1) {
                            boolean repeated = (x >= lo && wing(source.argb[offset - lo]))
                                    || (x >= hi && wing(source.argb[offset - hi]));
                            if (!repeated) samples = 0;
                        }
                        lastBlue = x;
                        mostSamples = Math.max(mostSamples, ++samples);
                        longestRow = Math.max(longestRow, ++contiguous);
                        longestCol = Math.max(longestCol, ++columns[x]);
                    } else {
                        contiguous = 0;
                        columns[x] = 0;
                    }
                }
            }
            horizontal = longestRow;
            sampled = mostSamples;
            vertical = longestCol;
        }

        private boolean wing(int pixel) {
            return blue(pixel) - Color.red(pixel) >= threshold;
        }

        boolean streak() {
            // Compare the full colored wing with its height. A single tap can
            // be almost square even when its repeated pattern spans the car.
            return peak >= 8 && sampled >= Math.max(10, width / 33)
                    && sampled >= 2.6f * Math.max(1, vertical);
        }

        @Override public String toString() {
            return "pico=" + peak + ", limiar=" + threshold + ", faixa=" + horizontal + "×" + vertical
                    + ", amostras=" + sampled
                    + " em " + width + " px";
        }
    }

    private static final class Composite {
        final int candidates, colored;

        Composite(Pixels dark, Pixels lit, Pixels mask, Shape shape) {
            check(dark.w == lit.w && dark.h == lit.h, "As dimensões da cena mudaram durante a captura");
            int considered = 0, blueChanged = 0;
            int wingLimit = Math.max(shape.threshold + 1, shape.peak * 2 / 3);
            for (int y = 0; y < lit.h; y++) {
                int maskRow = (2 * y + 1) * mask.h / (2 * lit.h) * mask.w;
                for (int x = 0; x < lit.w; x++) {
                    int wing = blue(mask.argb[maskRow + (2 * x + 1) * mask.w / (2 * lit.w)]);
                    if (wing < shape.threshold || wing >= wingLimit) continue;
                    int before = dark.argb[y * lit.w + x], after = lit.argb[y * lit.w + x];
                    // Exclude clear background, the emissive lens itself and glare clipped by tone mapping.
                    if (Color.alpha(before) < 215 || Color.alpha(after) < 215) continue;
                    if (Color.red(after) - Color.red(before) > 32 || Color.blue(after) >= 253) continue;
                    considered++;
                    int db = blue(after) - blue(before);
                    int dr = Color.red(after) - Color.red(before);
                    if (db >= 3 && db - dr >= 2) blueChanged++;
                }
            }
            candidates = considered;
            colored = blueChanged;
        }

        @Override public String toString() { return "ganho de azul=" + colored + "/" + candidates + " px"; }
    }

    private static void checkClassifier() {
        check(!new Shape(synthetic(false, true)).streak(), "Dois halos radiais não formam uma faixa");
        check(!new Shape(synthetic(false, false)).streak(), "Luz difusa no piso não forma uma faixa");
        Pixels interrupted = new Pixels(1344, 16);
        for (int i = 0; i < 8; i++) {
            for (int x = 0; x < 5; x++) interrupted.argb[8 * interrupted.w + i * 8 + x] = Color.BLUE;
        }
        check(new Shape(interrupted).streak(), "Amostras horizontais espaçadas em oito pixels");
        interrupted.argb[8 * interrupted.w + 4] = Color.BLACK;
        check(!new Shape(interrupted).streak(), "Uma lacuna não conta como um pixel de luz");
        interrupted = new Pixels(1344, 16);
        for (int i = 0; i < 8; i++) {
            for (int x = 0; x < 5; x++) interrupted.argb[8 * interrupted.w + i * 13 + x] = Color.BLUE;
        }
        check(!new Shape(interrupted).streak(), "Grupos independentes não formam uma faixa");
        Pixels thick = new Pixels(1344, 18);
        for (int y = 0; y < thick.h; y++) {
            for (int x = 0; x < 64; x++) {
                if (x % 8 < 5) thick.argb[y * thick.w + x] = Color.BLUE;
            }
        }
        check(!new Shape(thick).streak(), "Grupos altos demais não formam uma faixa horizontal");
        Pixels mask = synthetic(true, false);
        Shape shape = new Shape(mask);
        check(shape.streak(), "Asas horizontais isoladas devem ser detectadas");
        Pixels dark = new Pixels(mask.w, mask.h);
        Pixels neutral = new Pixels(mask.w, mask.h);
        Pixels tinted = new Pixels(mask.w, mask.h);
        for (int i = 0; i < mask.argb.length; i++) {
            int gain = blue(mask.argb[i]) / 3;
            dark.argb[i] = Color.rgb(20, 20, 20);
            neutral.argb[i] = Color.rgb(20 + gain, 20 + gain, 20 + gain);
            tinted.argb[i] = Color.rgb(20 + gain / 4, 20 + gain / 2, 20 + gain);
        }
        check(new Composite(dark, neutral, mask, shape).colored == 0, "Halo neutro não deve simular o ganho azul");
        check(new Composite(dark, tinted, mask, shape).colored >= 4, "A faixa visível deve acrescentar cor no frame");
    }

    private static Pixels synthetic(boolean streak, boolean radial) {
        Pixels pixels = new Pixels(256, 144);
        for (int y = 0; y < pixels.h; y++) for (int x = 0; x < pixels.w; x++) {
            double dx = Math.min(Math.abs(x - 78), Math.abs(x - 175));
            double dy = Math.abs(y - 64);
            double sx = streak ? 21 : radial ? 9 : 34;
            double sy = streak ? 2.1 : sx;
            int value = (int) Math.round(100 * Math.exp(-dx * dx / (sx * sx) - dy * dy / (sy * sy)));
            pixels.argb[y * pixels.w + x] = Color.rgb(value / 4, value / 2, value);
        }
        return pixels;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
