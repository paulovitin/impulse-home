package com.havalh6.viewer;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.util.Log;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.IntBuffer;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

final class NativeWindCheck {
    private static final String CAMERA = "wind_check_overhead";
    private static final String CAMERA_POSE = "90,87,.92,0,0";
    private static final int MIN_TRAIL_PIXELS = 8;
    private static final int ROOF = 0;
    private static final int ABOVE = 1;
    private static final int BELOW = 2;

    private final NativeBenchmark test;
    private final MainActivity activity;
    private final NativeHome home;
    private final NativeSceneView scene;

    private NativeWindCheck(NativeBenchmark test, MainActivity activity, NativeHome home) {
        this.test = test;
        this.activity = activity;
        this.home = home;
        scene = home.scene;
    }

    static void verify(NativeBenchmark test, MainActivity activity, NativeHome home) throws Exception {
        new NativeWindCheck(test, activity, home).run();
    }

    private void run() throws Exception {
        byte[] hev = profile("hev");
        byte[] gt = profile("gt");
        check(!Arrays.equals(hev, gt), "HEV and GT have the same mesh silhouette");
        SavedState saved = new SavedState();
        test.runOnMainSync(() -> {
            try {
                Bitmap initial = scene.captureFrame();
                if (initial != null) initial.recycle();
                saved.camera = scene.lastFramePose();
            } finally {
                saved.trim = home.trim();
                saved.xray = home.desktop.store.active().config.optBoolean("nativeXray");
                saved.orbit = home.flag("camOrbitEnabled", false);
                saved.events = home.flag("camEventEnabled", false);
                saved.cycle = home.flag("camCycleEnabled", false);
                saved.orthographic = home.flag("camOrthoEnabled", false);
                saved.performance = home.pref("resScaleMode", "off");
                saved.speed = home.number("motionSpeed", 0) * 40;
                saved.steer = home.number("wheelAngle", 0);
            }
        });
        try {
            check(NativeSceneView.isValidPose(saved.camera), "Could not save the original camera");
            test.runOnMainSync(() -> {
                home.desktop.setXray(false);
                scene.setOrbit(false);
                scene.setEventCamera(false);
                scene.setCameraCycle(false);
                scene.setSpeedKmh(0);
                scene.setSteeringDegrees(0);
                scene.setCameraSlot(CAMERA, CAMERA_POSE);
            });
            verifyTrim("hev");
            verifyTrim("gt");
        } finally {
            test.runOnMainSync(() -> scene.setSpeedKmh(0));
            try {
                loadTrim(saved.trim);
            } finally {
                test.runOnMainSync(() -> {
                    scene.setCameraSlot(CAMERA, "");
                    scene.setPerfMode(saved.performance);
                    scene.setOrthographic(saved.orthographic);
                    home.desktop.setXray(saved.xray);
                    if (NativeSceneView.isValidPose(saved.camera)) scene.restorePose(saved.camera, null);
                    scene.setOrbit(saved.orbit);
                    scene.setEventCamera(saved.events);
                    scene.setCameraCycle(saved.cycle);
                    scene.setSpeedKmh(saved.speed);
                    scene.setSteeringDegrees(saved.steer);
                });
            }
        }
    }

    private void verifyTrim(String trim) {
        loadTrim(trim);
        test.runOnMainSync(() -> {
            scene.setPerfMode("off");
            scene.setOrthographic(true);
            scene.setCameraPreset(CAMERA);
        });
        Bitmap stationary = captureOverhead(trim);
        int width = stationary.getWidth();
        int height = stationary.getHeight();
        int[] baseline = new int[width * height];
        try {
            stationary.copyPixelsToBuffer(IntBuffer.wrap(baseline));
        } finally {
            stationary.recycle();
        }
        Rect body = bodyBounds(baseline, width, height);
        check(body.width() > 100 && body.height() > 45, "No vehicle silhouette for " + trim);
        int[] actual = new int[baseline.length];
        int[] counts = new int[3];
        int[] peaks = new int[3];
        test.runOnMainSync(() -> scene.setSpeedKmh(39));
        // Cover the initial launch window as well as the immediate threshold transition.
        for (int i = 0; i < 9; i++) {
            SystemClock.sleep(310);
            sample(baseline, actual, width, height, body, counts);
            check(quiet(counts), trim + " rendered a trail at 39 km/h: " + Arrays.toString(counts));
        }

        test.runOnMainSync(() -> scene.setSpeedKmh(68));
        for (int i = 0; i < 32; i++) {
            SystemClock.sleep(170);
            sample(baseline, actual, width, height, body, counts);
            for (int lane = 0; lane < peaks.length; lane++) peaks[lane] = Math.max(peaks[lane], counts[lane]);
            if (peaks[ROOF] >= MIN_TRAIL_PIXELS && peaks[ABOVE] >= MIN_TRAIL_PIXELS
                    && peaks[BELOW] >= MIN_TRAIL_PIXELS) break;
        }
        check(peaks[ROOF] >= MIN_TRAIL_PIXELS,
                trim + " did not draw the roof trail in its centre corridor at 68 km/h: " + Arrays.toString(peaks));
        check(peaks[ABOVE] >= MIN_TRAIL_PIXELS && peaks[BELOW] >= MIN_TRAIL_PIXELS,
                trim + " did not draw both flank trails at 68 km/h: " + Arrays.toString(peaks));

        test.runOnMainSync(() -> scene.setSpeedKmh(39));
        SystemClock.sleep(600);
        sample(baseline, actual, width, height, body, counts);
        check(quiet(counts), trim + " left a trail below 40 km/h: " + Arrays.toString(counts));
        test.runOnMainSync(() -> scene.setSpeedKmh(0));
        SystemClock.sleep(600);
        sample(baseline, actual, width, height, body, counts);
        check(quiet(counts), trim + " left a trail after stopping: " + Arrays.toString(counts));
        Log.i("H6Native", "Wind " + trim + " peak roof/flank/flank " + Arrays.toString(peaks));
        android.os.Bundle result = new android.os.Bundle();
        result.putString("wind", trim + " " + Arrays.toString(peaks));
        test.sendStatus(1, result);
    }

    private static boolean quiet(int[] counts) {
        return counts[ROOF] + counts[ABOVE] + counts[BELOW] < 5;
    }

    private void sample(int[] baseline, int[] actual, int width, int height, Rect body, int[] counts) {
        Bitmap frame = capture();
        try {
            check(frame.getWidth() == width && frame.getHeight() == height,
                    "The scene was resized during the wind comparison");
            // Read premultiplied RGB as stored. getPixels() discards additive light at alpha zero.
            frame.copyPixelsToBuffer(IntBuffer.wrap(actual));
        } finally {
            frame.recycle();
        }
        Arrays.fill(counts, 0);
        float mid = body.exactCenterY();
        int margin = Math.max(8, body.width() / 80);
        // A nearly overhead camera maps the roof's ±0.2 car-width corridor to
        // the centre of the image. Flanks stay at least 0.3 car widths out.
        float roofEdge = body.height() * .22f;
        float flankEdge = body.height() * .27f;
        for (int y = 0; y < height; y++) {
            float dy = y - mid;
            int lane = Math.abs(dy) <= roofEdge ? ROOF : dy < -flankEdge ? ABOVE : dy > flankEdge ? BELOW : -1;
            if (lane < 0 || Math.abs(dy) > body.height()) continue;
            int row = y * width;
            for (int x = 0; x < width; x++) {
                if (x >= body.left - margin && x <= body.right + margin) continue;
                int i = row + x;
                int green = ((actual[i] >> 8) & 255) - ((baseline[i] >> 8) & 255);
                if (green > 10) {
                    if ((actual[i] >>> 24) > (baseline[i] >>> 24) + 10)
                        throw new AssertionError("Airflow increased coverage outside the vehicle at " + x + "," + y
                                + " by " + ((actual[i] >>> 24) - (baseline[i] >>> 24)) + " alpha, green +" + green);
                    counts[lane]++;
                }
            }
        }
    }

    private static Rect bodyBounds(int[] pixels, int width, int height) {
        Rect body = new Rect(width, height, 0, 0);
        for (int y = 0; y < height; y += 2) {
            for (int x = 0; x < width; x += 2) {
                if ((pixels[y * width + x] >>> 24) < 245) continue;
                body.left = Math.min(x, body.left);
                body.right = Math.max(x, body.right);
                body.top = Math.min(y, body.top);
                body.bottom = Math.max(y, body.bottom);
            }
        }
        return body;
    }

    private Bitmap capture() {
        AtomicReference<Bitmap> frame = new AtomicReference<>();
        for (int i = 0; i < 30; i++) {
            test.runOnMainSync(() -> frame.set(scene.captureFrame()));
            if (frame.get() != null) return frame.get();
            SystemClock.sleep(45);
        }
        throw new AssertionError("No complete vehicle frame during the wind check");
    }

    private Bitmap captureOverhead(String trim) {
        // Switching bodies can still have GPU work pending at model readiness.
        // Wait through the 1.05 s camera flight before requesting the first readback.
        SystemClock.sleep(1_100);
        long deadline = SystemClock.elapsedRealtime() + 5_000;
        AtomicReference<Bitmap> frame = new AtomicReference<>();
        do {
            test.runOnMainSync(() -> frame.set(scene.captureFrame()));
            NativeSceneCameraPose pose = NativeSceneCameraPose.decode(scene.lastFramePose());
            if (frame.get() != null) {
                if (isOverhead(pose)) return frame.get();
                frame.get().recycle();
            }
            SystemClock.sleep(150);
        } while (SystemClock.elapsedRealtime() < deadline);
        throw new AssertionError("Missing overhead pose for " + trim + ", got " + scene.lastFramePose());
    }

    private static boolean isOverhead(NativeSceneCameraPose pose) {
        // Shortest-path flights can end at -270 degrees instead of +90.
        return pose != null && pose.frameOrthographic
                && Math.abs(Math.IEEEremainder(pose.azimuth - 90, 360)) < .02
                && Math.abs(87 - pose.elevation) < .02f && Math.abs(.92f - pose.zoom) < .001f;
    }

    private void loadTrim(String trim) {
        test.runOnMainSync(() -> {
            if (!trim.equals(home.trim())) home.loadTrim(trim);
        });
        AtomicBoolean ready = new AtomicBoolean();
        for (int i = 0; i < 120; i++) {
            test.runOnMainSync(() -> ready.set(home.interactive() && trim.equals(home.trim())));
            if (ready.get()) return;
            SystemClock.sleep(100);
        }
        throw new AssertionError("Unable to load " + trim + " for the wind check");
    }

    private byte[] profile(String trim) throws IOException {
        byte[] data = new byte[240];
        try (DataInputStream input = new DataInputStream(activity.getAssets().open(
                "scene-wind/haval-h6-" + trim + "-lite.bin"))) {
            input.readFully(data);
            check(input.read() == -1, "Incorrect wind profile length: " + trim);
        }
        java.nio.ByteBuffer profile = java.nio.ByteBuffer.wrap(data);
        check(profile.getInt() == 0x4957494e && profile.getInt() == 1, "Invalid wind profile: " + trim);
        float start = profile.getFloat(), end = profile.getFloat();
        check(Float.isFinite(start) && Float.isFinite(end) && end > start + 1, "Invalid profile span: " + trim);
        float first = profile.getFloat(16), last = profile.getFloat(236);
        float crest = Float.NEGATIVE_INFINITY;
        for (int sample = 0; sample < 56; sample++) {
            float y = profile.getFloat();
            check(Float.isFinite(y), "Nonfinite silhouette: " + trim);
            if (sample >= 18 && sample < 38) crest = Math.max(crest, y);
        }
        check(crest > Math.max(first, last) + .15f, "The packed silhouette lacks its cabin crest: " + trim);
        return data;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static final class SavedState {
        String trim, camera, performance;
        boolean xray, orbit, events, cycle, orthographic;
        float speed, steer;
    }
}
