package com.havalh6.viewer;

import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Measures tyre-only updates at a fixed wheel pose and preserves the rendered evidence. */
final class NativeTyreCheck {
    private final NativeBenchmark runner;
    private final NativeHome home;
    private final NativeSceneView scene;
    private final File output;

    private NativeTyreCheck(NativeBenchmark runner, NativeHome home) {
        this.runner = runner;
        this.home = home;
        scene = home.scene;
        output = runner.getTargetContext().getExternalFilesDir("tyre-morph");
        check(output != null && (output.isDirectory() || output.mkdirs()), "No tyre snapshot directory");
    }

    static void verify(NativeBenchmark runner, NativeHome home) throws Exception {
        new NativeTyreCheck(runner, home).verify();
    }

    private void verify() throws Exception {
        String savedTrim = home.trim(), savedPose = scene.lastFramePose();
        boolean savedXray = home.desktop.store.active().config.optBoolean("nativeXray");
        try {
            check("gt".equals(savedTrim), "Tyre test requires a direct GT launch");
            checkTrim("gt", "gt", 5);
            checkTrim("phev34", "phev34", 8);
            checkTrim("gt", "gt-from-hev", 8);
        } finally {
            if (!savedTrim.equals(home.trim())) runner.loadTrim(savedTrim);
            runner.runOnMainSync(() -> {
                scene.setXray(savedXray);
                scene.setNight(home.desktop.effectiveNight());
                scene.setPerfMode(home.pref("resScaleMode", "off"));
                scene.setSteeringDegrees(0);
                scene.setSpeedKmh(home.number("motionSpeed", 0f) * 40f);
                if (NativeSceneView.isValidPose(savedPose)) scene.restorePose(savedPose, null);
                scene.setEventCamera(home.flag("camEventEnabled", false));
                scene.setCameraCycle(home.flag("camCycleEnabled", false));
                scene.setOrbit(home.flag("camOrbitEnabled", false));
            });
        }
    }

    private void checkTrim(String model, String trim, int expectedEntities) throws Exception {
        if (!model.equals(home.trim())) runner.loadTrim(model);
        String wheel = home.selectedWheel();
        float originalDiameter = home.wheelDiameter();
        JSONObject report = new JSONObject().put("trim", model).put("profile", trim);
        int[] entities = new int[5];
        try {
            long before = scene.getRenderedFrameCount();
            runner.runOnMainSync(() -> {
                scene.setPerfMode("off");
                scene.setXray(false);
                scene.setNight(false);
                scene.setEventCamera(false);
                scene.setCameraCycle(false);
                scene.setOrbit(false);
                scene.setSpeedKmh(0);
                scene.setSteeringDegrees(0);
                scene.setCameraPreset("side");
            });
            frame(before).recycle();
            float brake = scene.fittedWheelDepth();
            Pixels small = morph(trim, "19", 19f, expectedEntities, entities, 0);
            Pixels previous = small;
            JSONArray steps = new JSONArray();
            for (int diameter = 20; diameter <= 22; diameter++) {
                Pixels current = morph(trim, Integer.toString(diameter), diameter, expectedEntities, entities, diameter - 19);
                Difference step = differences(previous, current);
                JSONObject metrics = step.json().put("from", diameter - 1).put("to", diameter);
                steps.put(metrics);
                check(step.first > 0 && step.second > 0, trim + " tyre change missing at either axle " + metrics);
                checkLocalized(step, trim + " " + (diameter - 1) + "→" + diameter);
                previous = current;
            }
            Pixels restored = morph(trim, "19-return", 19f, expectedEntities, entities, 4);
            check(wheel.equals(home.selectedWheel()) && originalDiameter == home.wheelDiameter()
                    && Float.compare(brake, scene.fittedWheelDepth()) == 0, "The tyre hook changed rim or brake fit");

            Difference motion = differences(small, previous);
            Difference reversal = differences(small, restored);
            report.put("width", small.width).put("height", small.height)
                    .put("counts", new JSONArray().put(entities[0]).put(entities[1]).put(entities[2])
                            .put(entities[3]).put(entities[4]))
                    .put("steps", steps)
                    .put("change19To22", motion.json()).put("changeOnReturn", reversal.json());

            int minChanged = Math.max(6, Math.round(24f * small.width * small.height / (1920f * 720f)));
            check(motion.first >= minChanged && motion.second >= minChanged,
                    "Tyre change missing at either axle " + report);
            checkLocalized(motion, trim + " 19→22");
            check(reversal.first + reversal.second + reversal.outside
                            <= Math.max(12, (motion.first + motion.second) / 20),
                    "Returning to 19 inches did not restore the frame " + report);
            JSONArray applied = new JSONArray();
            for (int diameter : new int[]{22, 19}) applied.put(checkAppliedSize(trim, diameter, expectedEntities));
            report.put("normalResize", applied);
            Bundle status = new Bundle();
            status.putString("tyreMorph", report.toString());
            runner.sendStatus(1, status);
        } finally {
            runner.runOnMainSync(() -> scene.setWheelSizeInches(originalDiameter));
        }
    }

    private JSONObject checkAppliedSize(String trim, int diameter, int expectedEntities) throws Exception {
        long before = scene.getRenderedFrameCount();
        runner.runOnMainSync(() -> scene.setWheelSizeInches(diameter));
        Pixels installed = snapshot(before, trim, diameter + "-resize");
        int[] entities = new int[1];
        Pixels forced = morph(trim, diameter + "-resize-forced", diameter, expectedEntities, entities, 0);
        Difference delta = differences(installed, forced);
        check(delta.first + delta.second + delta.outside <= 12,
                trim + " " + diameter + " resize did not install the target tyre " + delta.json());
        return delta.json().put("diameter", diameter).put("count", entities[0]);
    }

    private static void checkLocalized(Difference delta, String stage) throws Exception {
        check(delta.outside <= Math.max(24, (delta.first + delta.second) / 4),
                "Visible change extended beyond the wheels " + stage + " " + delta.json());
    }

    private Pixels morph(String trim, String stage, float diameter, int expectedEntities, int[] entities, int index)
            throws Exception {
        long before = scene.getRenderedFrameCount();
        AtomicInteger installed = new AtomicInteger(-1);
        runner.runOnMainSync(() -> installed.set(scene.checkTyreMorph(diameter)));
        entities[index] = installed.get();
        check(entities[index] == expectedEntities, trim + " " + stage + " linked " + entities[index]
                + " tyre entities, expected " + expectedEntities);
        return snapshot(before, trim, stage);
    }

    private Pixels snapshot(long before, String trim, String stage) throws Exception {
        Bitmap image = frame(before);
        try {
            check("side".equals(scene.activeCameraPreset()), "Wheel comparison left the profile camera");
            try (FileOutputStream out = new FileOutputStream(new File(output, trim + "-" + stage + ".png"))) {
                check(image.compress(Bitmap.CompressFormat.PNG, 100, out), "Could not save tyre frame");
            }
            return new Pixels(image);
        } finally {
            image.recycle();
        }
    }

    private Bitmap frame(long after) {
        long deadline = SystemClock.uptimeMillis() + 5000;
        while (SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(75);
            if (scene.getRenderedFrameCount() <= after) continue;
            AtomicReference<Bitmap> image = new AtomicReference<>();
            runner.runOnMainSync(() -> image.set(scene.captureThumbnail(1920)));
            // Capture waits for the camera pose and the displayed texture to agree.
            if (image.get() != null) return image.get();
        }
        throw new AssertionError("No stable profile frame after tyre update");
    }

    private static Difference differences(Pixels a, Pixels b) {
        check(a.width == b.width && a.height == b.height, "Tyre viewport changed");
        Difference diff = new Difference();
        // The centered side preset puts the stock PHEV axles near these points.
        // A broad ring also covers the GT's offset and excludes the central hub.
        for (int y = 0, i = 0; y < a.height; y++) {
            float dy = y * 720f / a.height - 412;
            for (int x = 0; x < a.width; x++, i++) {
                int first = a.argb[i], second = b.argb[i];
                if (Math.abs((first & 255) - (second & 255)) <= 8
                        && Math.abs((first >> 8 & 255) - (second >> 8 & 255)) <= 8
                        && Math.abs((first >> 16 & 255) - (second >> 16 & 255)) <= 8) continue;
                float position = x * 1920f / a.width;
                if (aroundTyre(position - 843, dy)) diff.first++;
                else if (aroundTyre(position - 1076, dy)) diff.second++;
                else diff.outside++;
            }
        }
        return diff;
    }

    private static boolean aroundTyre(float dx, float dy) {
        float radiusSquared = dx * dx + dy * dy;
        return radiusSquared >= 12 * 12 && radiusSquared <= 65 * 65;
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static final class Difference {
        int first, second, outside;

        JSONObject json() throws Exception {
            return new JSONObject().put("leftWheelPixels", first).put("rightWheelPixels", second)
                    .put("outsidePixels", outside);
        }
    }

    private static final class Pixels {
        final int width, height;
        final int[] argb;

        Pixels(Bitmap image) {
            width = image.getWidth();
            height = image.getHeight();
            argb = new int[width * height];
            image.getPixels(argb, 0, width, 0, 0, width, height);
        }
    }
}
