package com.havalh6.viewer;

import android.graphics.Bitmap;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/** Full-resolution, transparent body references on the stationary DEMO desktop. */
final class NativeBodyFrameCheck {
    private static final String[] PANELS = {"doorFLOpen", "doorFROpen", "doorRLOpen", "doorRROpen",
            "trunkOpen", "windowFL", "windowFR", "windowRL", "windowRR", "sunroofOpen", "curtainOpen",
            "mirrorsOpen"};

    private final NativeBenchmark runner;
    private final NativeHome home;
    private final NativeSceneView scene;
    private final File output;

    NativeBodyFrameCheck(NativeBenchmark runner, NativeHome home, String directory) {
        this.runner = runner;
        this.home = home;
        scene = home.scene;
        output = runner.getTargetContext().getExternalFilesDir(directory);
        if (output == null) throw new AssertionError("Body frame storage unavailable");
    }

    static void verify(NativeBenchmark runner, NativeHome home) throws IOException {
        new NativeBodyFrameCheck(runner, home, "body-frames").verify();
    }

    String startPose() {
        runner.sceneFrame().recycle();
        String saved = scene.lastFramePose();
        if (!NativeSceneView.isValidPose(saved)) throw new AssertionError("No initial body pose");
        return saved;
    }

    void prepare() {
        runner.runOnMainSync(() -> {
            scene.setPerfMode("off");
            scene.setOrbit(false);
            scene.setEventCamera(false);
            scene.setCameraCycle(false);
            scene.setSpeedKmh(0);
            scene.setSteeringDegrees(0);
            scene.setNight(false);
            scene.setXray(false);
            for (int i = 0; i < PANELS.length; i++) scene.setOpeningFromSlider(i, 0);
        });
    }

    private void verify() throws IOException {
        String initial = home.trim();
        if (!"gt".equals(initial)) throw new AssertionError("Expected a direct GT launch");
        String saved = startPose();
        try {
            for (String trim : new String[]{"gt", "phev34"}) {
                if (!trim.equals(home.trim())) runner.loadTrim(trim);
                prepare();
                capture("front", "front", 1);
                capture("side", "side", 1);
                capture("rear", "rear", 1);
                capture("frontSide", "detail", 1.8f);
                runner.runOnMainSync(() -> doors(.5f));
                capture("frontTopSide", "doors50", 1);
                runner.runOnMainSync(() -> doors(0));
            }
        } finally {
            try {
                if (!initial.equals(home.trim())) runner.loadTrim(initial);
            } finally {
                runner.runOnMainSync(() -> restore(saved));
            }
        }
    }

    private void doors(float fraction) {
        for (int i = 0; i < 4; i++) scene.setOpeningFromSlider(i, fraction);
    }

    void restore(String saved) {
        for (int i = 0; i < PANELS.length; i++) {
            float fallback = i >= NativeSceneState.WINDOWS && i < NativeSceneState.ROOF
                    ? home.number("windowsOpen", 0) : 0;
            scene.setOpeningFromSlider(i, Math.round(home.number(PANELS[i], fallback)) / 100f);
        }
        scene.setPerfMode(home.pref("resScaleMode", "off"));
        scene.setSteeringDegrees(home.number("wheelAngle", 0));
        scene.setSpeedKmh(home.number("motionSpeed", 0) * 40);
        scene.setNight(home.desktop.effectiveNight());
        scene.setXray(home.desktop.store.active().config.optBoolean("nativeXray", false));
        scene.restorePose(saved, null);
        scene.setEventCamera(home.flag("camEventEnabled", false));
        scene.setCameraCycle(home.flag("camCycleEnabled", false));
        scene.setOrbit(home.flag("camOrbitEnabled", false));
    }

    void capture(String preset, String name, float zoom) throws IOException {
        capture(preset, name, zoom, null);
    }

    void capture(String preset, String name, float zoom, int[] pixels) throws IOException {
        // Jump directly to the preset angles and fit each body using the same zoom.
        NativeSceneCameraPose view = NativeSceneCameraFlight.preset(preset);
        String pose = new NativeSceneCameraPose(view.azimuth, view.elevation, zoom, 0, 0).encode();
        long requested = System.nanoTime();
        runner.runOnMainSync(() -> scene.restorePose(pose, null));
        runner.awaitCameraFrame(preset, requested);
        Bitmap frame = runner.sceneFrame();
        try {
            NativeSceneCameraPose shown = NativeSceneCameraPose.decode(scene.lastFramePose());
            if (shown == null || !shown.hasFrame() || Math.abs(shown.zoom - zoom) > .001f
                    || Math.abs(Math.IEEEremainder(shown.azimuth - view.azimuth, 360)) > .01
                    || Math.abs(shown.elevation - view.elevation) > .01) {
                throw new AssertionError("Unexpected " + name + " pose " + scene.lastFramePose());
            }
            if (frame.getWidth() != 1920 || frame.getHeight() != 720 || !frame.hasAlpha()) {
                throw new AssertionError("Expected a transparent 1920x720 scene");
            }
            if (pixels != null) frame.getPixels(pixels, 0, 1920, 0, 0, 1920, 720);
            File file = new File(output, home.trim() + "-" + name + ".png");
            try (FileOutputStream out = new FileOutputStream(file)) {
                if (!frame.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException(name);
            }
        } finally {
            frame.recycle();
        }
    }
}
