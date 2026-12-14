package com.havalh6.viewer;

import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.net.Uri;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;

final class NativePaintReflectionCheck {
    private final Instrumentation runner;
    private final NativeSceneView scene;

    private NativePaintReflectionCheck(Instrumentation runner, NativeHome home) {
        this.runner = runner;
        scene = home.scene;
    }

    static void verify(Instrumentation runner, NativeHome home) {
        NativePaintReflectionCheck test = new NativePaintReflectionCheck(runner, home);
        String environment = home.pref("hdriKey", "dyad");
        String camera = home.scene.lastFramePose();
        try {
            test.run();
        } finally {
            runner.runOnMainSync(() -> {
                home.scene.setSpeedKmh(0);
                if (environment.startsWith("content://")) home.scene.setCustomHdri(Uri.parse(environment));
                else home.scene.setEnvironment(environment);
                if (NativeSceneView.isValidPose(camera)) home.scene.restorePose(camera, null);
                home.scene.setOrbit(home.flag("camOrbitEnabled", false));
                home.scene.setCameraCycle(home.flag("camCycleEnabled", false));
            });
        }
    }

    private void run() {
        runner.runOnMainSync(() -> {
            scene.setSpeedKmh(0);
            scene.setOrbit(false);
            scene.setCameraCycle(false);
            scene.setXray(false);
            scene.setCameraPreset("topSide");
            scene.setEnvironment("dyad");
        });
        SystemClock.sleep(1_600);
        Bitmap dyadFrame = capture();
        Rect paint;
        Rect hood;
        int[] dyad;
        try {
            Rect body = bodyBounds(dyadFrame);
            paint = new Rect(body.left + body.width() / 12, body.top + body.height() / 10,
                    body.right - body.width() / 12, body.top + body.height() * 67 / 100);
            hood = new Rect(body.left + body.width() * 14 / 100, body.top + body.height() * 37 / 100,
                    body.left + body.width() * 29 / 100, body.top + body.height() * 63 / 100);
            dyad = pixels(dyadFrame, hood);
        } finally {
            dyadFrame.recycle();
        }

        runner.runOnMainSync(() -> scene.setEnvironment("st_peters"));
        await(hood, dyad, false);
        runner.runOnMainSync(() -> scene.setEnvironment("dyad"));
        Difference control = difference(dyad, await(hood, dyad, true));
        check(control.mean <= 0.05, "Static HDR switch did not restore Dyad " + control);

        runner.runOnMainSync(() -> scene.setEnvironment("st_peters"));
        int[] stillHood = await(hood, dyad, false);
        int[] stillHdr = capture(paint);
        runner.runOnMainSync(() -> scene.setSpeedKmh(40));
        SystemClock.sleep(2_400);
        runner.runOnMainSync(() -> scene.setSpeedKmh(0));
        SystemClock.sleep(450);
        int[] moved = capture(paint);
        int[] movedHood = capture(hood);
        Difference phase = difference(stillHdr, moved);
        check(phase.samples > 500 && phase.changed > 60 && phase.mean > 0.15,
                "Driving did not move the paint reflection " + phase);
        Difference hoodPhase = difference(stillHood, movedHood);
        check(hoodPhase.samples > 500 && hoodPhase.changed > 60 && hoodPhase.mean > 0.15,
                "Driving did not move the hood reflection " + hoodPhase);
        SystemClock.sleep(550);
        Difference stopped = difference(moved, capture(paint));
        check(stopped.mean <= 0.05, "Stopping did not hold the reflection phase " + stopped);

        runner.runOnMainSync(() -> scene.setEnvironment("dyad"));
        int[] stoppedDyad = await(hood, movedHood, false);
        Difference acrossWheelMotion = difference(dyad, stoppedDyad);
        // Keep wheel orientation fixed for both sides of the restoration comparison.
        runner.runOnMainSync(() -> scene.setEnvironment("st_peters"));
        await(hood, stoppedDyad, false);
        runner.runOnMainSync(() -> scene.setEnvironment("dyad"));
        Difference restored = difference(stoppedDyad, await(hood, stoppedDyad, true));
        check(restored.mean <= 0.05, "Dyad did not restore the paint after driving " + restored);
        Log.i("H6Native", "Paint reflection moved " + phase + ", hood " + hoodPhase
                + ", stopped " + stopped + ", no-motion control " + control
                + ", after driving " + acrossWheelMotion + ", restored " + restored);
    }

    private int[] await(Rect area, int[] reference, boolean equal) {
        Difference last = null;
        int[] candidate = null;
        for (int attempt = 0; attempt < 34; attempt++) {
            SystemClock.sleep(180);
            candidate = capture(area);
            last = difference(reference, candidate);
            boolean matched = equal ? last.mean <= 0.05 : last.changed > 100 && last.mean > 0.5;
            if (matched) return candidate;
        }
        if (equal && candidate != null) {
            writeDiagnostic("baseline", area, reference);
            writeDiagnostic("restored", area, candidate);
        }
        throw new AssertionError((equal ? "Dyad paint did not match its baseline"
                : "The HDR environment did not replace Dyad") + " " + last);
    }

    private void writeDiagnostic(String label, Rect area, int[] pixels) {
        File file = new File(runner.getTargetContext().getCacheDir(), "native-hdr-check-" + label + ".png");
        Bitmap bitmap = Bitmap.createBitmap(pixels, area.width(), area.height(), Bitmap.Config.ARGB_8888);
        try (FileOutputStream output = new FileOutputStream(file)) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output);
            Log.i("H6Native", "Paint reflection diagnostic " + file);
        } catch (IOException exception) {
            Log.w("H6Native", "Could not save paint reflection diagnostic", exception);
        } finally {
            bitmap.recycle();
        }
    }

    private Bitmap capture() {
        AtomicReference<Bitmap> result = new AtomicReference<>();
        for (int i = 0; i < 50; i++) {
            runner.runOnMainSync(() -> result.set(scene.captureFrame()));
            if (result.get() != null) return result.get();
            SystemClock.sleep(40);
        }
        throw new AssertionError("No complete vehicle frame to capture");
    }

    private int[] capture(Rect area) {
        Bitmap bitmap = capture();
        try {
            return pixels(bitmap, area);
        } finally {
            bitmap.recycle();
        }
    }

    private static Rect bodyBounds(Bitmap bitmap) {
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        int[] pixels = new int[width * height];
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
        int minX = width;
        int minY = height;
        int maxX = 0;
        int maxY = 0;
        for (int y = 0; y < height; y += 2) {
            for (int x = 0; x < width; x += 2) {
                if ((pixels[y * width + x] >>> 24) < 250) continue;
                minX = Math.min(x, minX);
                minY = Math.min(y, minY);
                maxX = Math.max(x, maxX);
                maxY = Math.max(y, maxY);
            }
        }
        int spanX = maxX - minX;
        int spanY = maxY - minY;
        check(spanX > 100 && spanY > 50, "Vehicle bounds were too small for paint comparison");
        return new Rect(minX, minY, maxX, maxY);
    }

    private static int[] pixels(Bitmap bitmap, Rect area) {
        int width = area.width();
        int[] pixels = new int[width * area.height()];
        bitmap.getPixels(pixels, 0, width, area.left, area.top, width, area.height());
        return pixels;
    }

    private static Difference difference(int[] first, int[] second) {
        int samples = 0;
        int changed = 0;
        int total = 0;
        for (int i = 0; i < first.length; i++) {
            int a = first[i];
            int b = second[i];
            if ((a >>> 24) < 250 || (b >>> 24) < 250) continue;
            samples++;
            int delta = Math.max(Math.abs((a & 255) - (b & 255)),
                    Math.max(Math.abs((a >>> 8 & 255) - (b >>> 8 & 255)), Math.abs((a >>> 16 & 255) - (b >>> 16 & 255))));
            total += delta;
            if (delta > 3) changed++;
        }
        return new Difference(samples, changed, samples == 0 ? Double.POSITIVE_INFINITY : (double) total / samples);
    }

    private static final class Difference {
        final int samples;
        final int changed;
        final double mean;

        Difference(int samples, int changed, double mean) {
            this.samples = samples;
            this.changed = changed;
            this.mean = mean;
        }

        @Override public String toString() {
            return changed + "/" + samples + " pixels, mean channel delta " + mean;
        }
    }

    private static void check(boolean pass, String message) {
        if (!pass) throw new AssertionError(message);
    }
}
